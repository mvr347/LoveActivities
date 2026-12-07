package dev.lovelace.loveactivities.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Persistent copy of the stakes held by running games.
 * <p>
 * The live escrow lives in {@code SessionManager} memory, so a crash or kill in the middle of a game used to destroy both
 * stakes: they were already charged and nothing remembered them. Every row here is a game that has not ended yet; on the
 * next start no game can be running, so every remaining row is orphaned and is turned into offline payouts for both
 * players.
 * <p>
 * Writes go through ONE ordered worker: with the shared 4-thread pool a {@code hold} and the {@code release} that follows
 * it could swap places, leaving an orphan row that refunds a finished game a second time on the next start.
 */
public final class EscrowDao {

    /** The dealer is not a player: its share of the pot is never refunded. */
    private final UUID npc;
    private final DatabaseManager db;
    private final Logger logger;
    private final ExecutorService ordered = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LoveActivities-Escrow");
        t.setDaemon(true);
        return t;
    });

    public EscrowDao(DatabaseManager db, Logger logger, UUID npc) {
        this.db = db;
        this.logger = logger;
        this.npc = npc;
    }

    /** Creates the table; called from {@link DatabaseManager} table setup. */
    public static void createTable(java.sql.Statement stmt) throws SQLException {
        stmt.executeUpdate("""
            CREATE TABLE IF NOT EXISTS session_escrow (
                session_id VARCHAR(36) PRIMARY KEY,
                player1 VARCHAR(36) NOT NULL,
                player2 VARCHAR(36) NOT NULL,
                amount1 BIGINT NOT NULL,
                amount2 BIGINT NOT NULL,
                created_at BIGINT NOT NULL
            );
        """);
    }

    private void run(Runnable task) {
        try {
            ordered.execute(task);
        } catch (RejectedExecutionException closed) {
            // After shutdown() nothing is queued any more: write inline so a late call is not lost.
            task.run();
        }
    }

    /** Records, or updates, the stakes of a running game. */
    public void hold(UUID session, UUID player1, UUID player2, long amount1, long amount2) {
        if (amount1 <= 0 && amount2 <= 0) {
            release(session);
            return;
        }
        run(() -> {
            try (Connection conn = db.getConnection()) {
                upsert(conn, session, player1, player2, amount1, amount2);
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to record escrow of game " + session, e);
            }
        });
    }

    /** Forgets a game. Called BEFORE the money is paid out: a lost refund beats a duplicated one. */
    public void release(UUID session) {
        run(() -> {
            try (Connection conn = db.getConnection()) {
                delete(conn, session);
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to release escrow of game " + session, e);
            }
        });
    }

    /** Drains queued writes; later calls run inline. Call after the games are cancelled, before the pool closes. */
    public void shutdown() {
        ordered.shutdown();
        try {
            if (!ordered.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.severe("Escrow queue did not drain within 10s; some rows may be stale");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Turns every leftover row into offline payouts, in one transaction.
     *
     * @return number of orphaned games refunded
     */
    public int recover() {
        try (Connection conn = db.getConnection()) {
            return recover(conn, npc);
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to recover orphaned game escrow", e);
            return 0;
        }
    }

    static void upsert(Connection conn, UUID session, UUID p1, UUID p2, long a1, long a2) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT OR REPLACE INTO session_escrow (session_id, player1, player2, amount1, amount2, created_at) VALUES (?,?,?,?,?,?)")) {
            ps.setString(1, session.toString());
            ps.setString(2, p1.toString());
            ps.setString(3, p2.toString());
            ps.setLong(4, a1);
            ps.setLong(5, a2);
            ps.setLong(6, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    static void delete(Connection conn, UUID session) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM session_escrow WHERE session_id = ?")) {
            ps.setString(1, session.toString());
            ps.executeUpdate();
        }
    }

    static int recover(Connection conn, UUID npc) throws SQLException {
        boolean auto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            int games = 0;
            try (PreparedStatement ps = conn.prepareStatement("SELECT player1, player2, amount1, amount2 FROM session_escrow");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    refund(conn, UUID.fromString(rs.getString(1)), rs.getLong(3), npc);
                    refund(conn, UUID.fromString(rs.getString(2)), rs.getLong(4), npc);
                    games++;
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM session_escrow")) {
                ps.executeUpdate();
            }
            conn.commit();
            return games;
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(auto);
        }
    }

    private static void refund(Connection conn, UUID player, long amount, UUID npc) throws SQLException {
        if (amount <= 0 || player.equals(npc)) return;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO offline_payouts (uuid, amount, reason) VALUES (?, ?, ?)")) {
            ps.setString(1, player.toString());
            ps.setLong(2, amount);
            ps.setString(3, "Escrow recovery after unclean shutdown");
            ps.executeUpdate();
        }
    }
}
