package pl.cherryjuice.otc.wallet

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.proof.ProofVerifier
import pl.cherryjuice.otc.proof.WalletCertificateMessage
import java.util.UUID

/** Storage-level crash/cancellation tests; fixture rows are not valid issued funds. */
@RunWith(AndroidJUnit4::class)
class WalletJournalTest {
    private fun id(n:Int)=Bytes.of(ByteArray(32){n.toByte()})
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun seed(db:WalletDatabase,state:String) {
        db.write { d ->
            val tx=id(3).hex()
            val coin=Coin(id(4),0uL,Output(100uL,id(6),id(7),id(2)))
            d.insertRow("coins","id" to coin.coinId.hex(),"origin" to coin.originId.hex(),"output_index" to "0",
                "amount" to "100","output" to encode(coin.output.toCbor()),"key_id" to id(6).hex(),
                "alias" to "otc-coin-fixture","proof" to byteArrayOf(1),"state" to state,"tx_id" to tx)
            d.insertRow("transfers","id" to tx,"body" to byteArrayOf(1),"bundle" to byteArrayOf(1),
                "ready" to byteArrayOf(1),"expected" to byteArrayOf(1),"peer" to id(8).hex(),"state" to state)
            d.insertRow("transfer_inputs","tx_id" to tx,"coin_id" to coin.coinId.hex(),"state" to state)
        }
    }
    private fun repo(db:WalletDatabase)=WalletRepository(db,id(1),id(2),
        ProofVerifier(WalletCertificateMessage { error("unused") }),{ error("unused trust") },{ null })

    @Test fun interruptedSigningRemainsLockedAfterReopen() {
        val name="journal-"+UUID.randomUUID()+".db"
        try {
            WalletDatabase(context,name).use { seed(it,"SIGNING") }
            repo(WalletDatabase(context,name)).use { wallet ->
                wallet.recoverInterruptedSigning()
                assertEquals(CoinState.UNCERTAIN,wallet.listCoins().single().state)
                assertFalse(wallet.cancelUnsigned(id(3)))
            }
            repo(WalletDatabase(context,name)).use { wallet ->
                assertEquals(CoinState.UNCERTAIN,wallet.listCoins().single().state)
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun unsignedCancellationReleasesOnlyPreparedCoin() {
        val name="journal-"+UUID.randomUUID()+".db"
        try {
            val db=WalletDatabase(context,name)
            seed(db,"PREPARED")
            repo(db).use { wallet ->
                assertTrue(wallet.cancelUnsigned(id(3)))
                assertEquals(CoinState.AVAILABLE,wallet.listCoins().single().state)
                assertFalse(wallet.cancelUnsigned(id(3)))
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun historyMigrationRetainsLegacyRecordsWithoutInventingDates() {
        val name="history-"+UUID.randomUUID()+".db"
        try {
            WalletDatabase(context,name).use { db ->
                seed(db,"PREPARED")
                db.write { d ->
                    assertNotNull(d.one("SELECT created_at FROM payment_history_time WHERE tx_id=? AND direction='OUT'",id(3).hex()){it.getLong(0)})
                    d.execSQL("DROP TRIGGER payment_history_out")
                    d.execSQL("DROP TRIGGER payment_history_in")
                    d.execSQL("DROP TRIGGER payment_history_online")
                    d.execSQL("DROP TABLE payment_history_time")
                }
                db.writableDatabase.version=4
            }
            WalletDatabase(context,name).use { db ->
                db.write { d ->
                    assertEquals("PREPARED",d.one("SELECT state FROM transfers WHERE id=?",id(3).hex()){it.getString(0)})
                    assertNull(d.one("SELECT created_at FROM payment_history_time WHERE tx_id=?",id(3).hex()){it.getLong(0)})
                    d.insertRow("transfers","id" to id(10).hex(),"body" to byteArrayOf(1),"bundle" to byteArrayOf(1),
                        "ready" to byteArrayOf(1),"expected" to byteArrayOf(1),"peer" to id(8).hex(),"state" to "PREPARED")
                    assertTrue(requireNotNull(d.one("SELECT created_at FROM payment_history_time WHERE tx_id=?",id(10).hex()){it.getLong(0)})>0)
                }
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun incomingRecoveryOnlyListsKnownTransfer() {
        val name="receive-"+UUID.randomUUID()+".db"
        try {
            val db=WalletDatabase(context,name)
            repo(db).use { wallet ->
                assertTrue(wallet.incomingRecoveries().isEmpty())
                db.write { d ->
                    d.insertRow("offers","id" to id(11).hex(),"expected" to byteArrayOf(1),"alias" to "test-offer")
                    d.insertRow("prepared","tx_id" to id(12).hex(),"offer_id" to id(11).hex(),"body" to byteArrayOf(1),
                        "bundle" to byteArrayOf(1),"ready" to byteArrayOf(1),"amount" to "500","expires" to 0L,"state" to "EXPIRED")
                }
                val record=wallet.incomingRecoveries().single()
                assertEquals(id(12),record.txId)
                assertEquals(500uL,record.amount)
                assertFalse(record.accepted)
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun failedTransactionRollsBackAllRows() {
        val name="journal-"+UUID.randomUUID()+".db"
        try {
            WalletDatabase(context,name).use { db ->
                try {
                    db.write { d ->
                        d.insertRow("quarantine","coin_id" to id(9).hex())
                        error("simulated failure")
                    }
                    fail("Expected failure")
                } catch (_:IllegalStateException) {}
                assertNull(db.write { d -> d.one("SELECT 1 FROM quarantine WHERE coin_id=?",id(9).hex()) { true } })
            }
        } finally { context.deleteDatabase(name) }
    }
}
