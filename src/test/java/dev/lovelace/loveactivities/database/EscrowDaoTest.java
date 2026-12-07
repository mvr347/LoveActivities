package dev.lovelace.loveactivities.database;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Stakes of a game the server never finished must come back as offline payouts, exactly once. */
class EscrowDaoTest {
    private static final UUID NPC = UUID.fromString("00000000-0000-0000-0000-000000001337");
    private Connection db;

    @BeforeEach
    void open() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement st = db.createStatement()) {
            EscrowDao.createTable(st);
            st.executeUpdate("CREATE TABLE offline_payouts (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid VARCHAR(36) NOT NULL,"
                    + " amount BIGINT NOT NULL, reason TEXT, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    @AfterEach
    void close() throws Exception {
        db.close();
    }

    private Map<UUID, Long> payouts() throws Exception {
        Map<UUID, Long> out = new HashMap<>();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, amount FROM offline_payouts")) {
            while (rs.next()) out.merge(UUID.fromString(rs.getString(1)), rs.getLong(2), Long::sum);
        }
        return out;
    }

    private int rows() throws Exception {
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM session_escrow")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    void unfinishedGameRefundsBothPlayersAndClearsTheRow() throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        EscrowDao.upsert(db, UUID.randomUUID(), a, b, 100, 250);

        assertEquals(1, EscrowDao.recover(db, NPC));

        assertEquals(Map.of(a, 100L, b, 250L), payouts());
        assertEquals(0, rows());
        assertEquals(0, EscrowDao.recover(db, NPC), "a second start must not refund again");
    }

    @Test
    void finishedGameLeavesNothingToRefund() throws Exception {
        UUID game = UUID.randomUUID();
        EscrowDao.upsert(db, game, UUID.randomUUID(), UUID.randomUUID(), 100, 100);
        EscrowDao.delete(db, game);

        assertEquals(0, EscrowDao.recover(db, NPC));
        assertEquals(Map.of(), payouts());
    }

    @Test
    void dealerShareIsNeverRefunded() throws Exception {
        UUID player = UUID.randomUUID();
        EscrowDao.upsert(db, UUID.randomUUID(), player, NPC, 500, 500);

        EscrowDao.recover(db, NPC);

        assertEquals(Map.of(player, 500L), payouts());
    }

    @Test
    void raisedStakeReplacesTheOldRow() throws Exception {
        UUID game = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        EscrowDao.upsert(db, game, a, b, 100, 100);
        EscrowDao.upsert(db, game, a, b, 300, 300);

        EscrowDao.recover(db, NPC);

        assertEquals(Map.of(a, 300L, b, 300L), payouts());
    }
}
