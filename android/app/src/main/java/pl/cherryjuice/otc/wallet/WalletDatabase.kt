package pl.cherryjuice.otc.wallet

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import pl.cherryjuice.otc.protocol.Bytes

internal fun Bytes.hex() = copy().joinToString("") { "%02x".format(it.toInt() and 255) }
internal fun String.idBytes() = Bytes.of(chunked(2).map { it.toInt(16).toByte() }.toByteArray())
internal fun values(vararg entries: Pair<String,Any?>) = ContentValues().apply {
    entries.forEach { (k,v) -> when(v) {
        null -> putNull(k)
        is String -> put(k,v)
        is ByteArray -> put(k,v)
        is Int -> put(k,v)
        is Long -> put(k,v)
        else -> error("Unsupported column")
    } }
}
internal fun SQLiteDatabase.rows(sql: String, vararg args: String, read: (Cursor)->Unit) {
    rawQuery(sql,args).use { c -> while(c.moveToNext()) read(c) }
}
internal fun <T> SQLiteDatabase.one(sql: String, vararg args: String, read: (Cursor)->T): T? =
    rawQuery(sql,args).use { c -> if(c.moveToFirst()) read(c) else null }
internal fun SQLiteDatabase.insertRow(table: String,vararg entries: Pair<String,Any?>) {
    insertOrThrow(table,null,values(*entries))
}
internal fun SQLiteDatabase.setState(table: String, state: String, where: String, vararg args: String): Int =
    update(table,values("state" to state),where,args)

/** Single private database per network and wallet. No destructive migration. */
internal class WalletDatabase(context: Context, name: String) :
    SQLiteOpenHelper(context.applicationContext,name,null,5) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        listOf(
            "CREATE TABLE coins(id TEXT PRIMARY KEY, origin TEXT NOT NULL, output_index TEXT NOT NULL, amount TEXT NOT NULL, output BLOB NOT NULL, key_id TEXT NOT NULL UNIQUE, alias TEXT NOT NULL UNIQUE, proof BLOB NOT NULL, state TEXT NOT NULL, tx_id TEXT)",
            "CREATE TABLE dependencies(coin_id TEXT NOT NULL REFERENCES coins(id), ancestor TEXT NOT NULL, PRIMARY KEY(coin_id,ancestor))",
            "CREATE INDEX dependencies_ancestor ON dependencies(ancestor)",
            "CREATE TABLE offers(id TEXT PRIMARY KEY, expected BLOB NOT NULL, alias TEXT NOT NULL UNIQUE, bound_tx TEXT)",
            "CREATE TABLE transfers(id TEXT PRIMARY KEY, body BLOB NOT NULL, bundle BLOB NOT NULL, ready BLOB NOT NULL, expected BLOB NOT NULL, change_alias TEXT UNIQUE, peer TEXT NOT NULL, state TEXT NOT NULL)",
            "CREATE TABLE transfer_inputs(tx_id TEXT NOT NULL REFERENCES transfers(id), coin_id TEXT NOT NULL REFERENCES coins(id), state TEXT NOT NULL, witness BLOB, PRIMARY KEY(tx_id,coin_id))",
            "CREATE TABLE outbox(tx_id TEXT PRIMARY KEY REFERENCES transfers(id), signed_tx BLOB NOT NULL, state TEXT NOT NULL)",
            "CREATE TABLE prepared(tx_id TEXT PRIMARY KEY, offer_id TEXT NOT NULL UNIQUE REFERENCES offers(id), body BLOB NOT NULL, bundle BLOB NOT NULL, ready BLOB NOT NULL, amount TEXT NOT NULL, expires INTEGER NOT NULL, state TEXT NOT NULL)",
            "CREATE TABLE inbox(tx_id TEXT PRIMARY KEY, coin_id TEXT NOT NULL UNIQUE REFERENCES coins(id), offer_id TEXT NOT NULL UNIQUE, session_id TEXT NOT NULL, peer TEXT NOT NULL)",
            "CREATE TABLE spends(coin_id TEXT PRIMARY KEY, tx_id TEXT NOT NULL, body BLOB NOT NULL, witness BLOB NOT NULL)",
            "CREATE TABLE conflicts(coin_id TEXT NOT NULL, tx_a TEXT NOT NULL, tx_b TEXT NOT NULL, body_a BLOB NOT NULL, witness_a BLOB NOT NULL, body_b BLOB NOT NULL, witness_b BLOB NOT NULL, reported INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(coin_id,tx_a,tx_b))",
            "CREATE TABLE quarantine(coin_id TEXT PRIMARY KEY)",
            "CREATE TABLE trust_state(id INTEGER PRIMARY KEY CHECK(id=1), package BLOB NOT NULL)",
            "CREATE TABLE settlement_queue(id TEXT PRIMARY KEY, coin_id TEXT NOT NULL REFERENCES coins(id), kind TEXT NOT NULL, body BLOB NOT NULL, target_alias TEXT UNIQUE, target_bundle BLOB, signature BLOB, result BLOB, state TEXT NOT NULL)",
            "CREATE TABLE conflict_packages(hash TEXT PRIMARY KEY, bundle BLOB NOT NULL)"
        ).forEach { db.execSQL(it) }
        addHistoryTimes(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion in 1..4 && newVersion==5) { "Explicit wallet migration required" }
        if(oldVersion==1) db.execSQL("CREATE TABLE trust_state(id INTEGER PRIMARY KEY CHECK(id=1), package BLOB NOT NULL)")
        if(oldVersion<=2) db.execSQL("CREATE TABLE settlement_queue(id TEXT PRIMARY KEY, coin_id TEXT NOT NULL REFERENCES coins(id), kind TEXT NOT NULL, body BLOB NOT NULL, target_alias TEXT UNIQUE, target_bundle BLOB, signature BLOB, result BLOB, state TEXT NOT NULL)")
        if(oldVersion<=3) db.execSQL("CREATE TABLE conflict_packages(hash TEXT PRIMARY KEY, bundle BLOB NOT NULL)")
        addHistoryTimes(db)
    }

    private fun addHistoryTimes(db:SQLiteDatabase) {
        // Existing records have no timestamp; leave them unknown instead of fabricating a date.
        db.execSQL("CREATE TABLE payment_history_time(tx_id TEXT NOT NULL,direction TEXT NOT NULL,created_at INTEGER NOT NULL,PRIMARY KEY(tx_id,direction))")
        db.execSQL("CREATE TRIGGER payment_history_out AFTER INSERT ON transfers BEGIN INSERT INTO payment_history_time VALUES(NEW.id,'OUT',CAST(strftime('%s','now') AS INTEGER)*1000); END")
        db.execSQL("CREATE TRIGGER payment_history_in AFTER INSERT ON inbox BEGIN INSERT INTO payment_history_time VALUES(NEW.tx_id,'IN',CAST(strftime('%s','now') AS INTEGER)*1000); END")
        db.execSQL("CREATE TRIGGER payment_history_online AFTER INSERT ON settlement_queue BEGIN INSERT INTO payment_history_time VALUES(NEW.id,NEW.kind,CAST(strftime('%s','now') AS INTEGER)*1000); END")
    }

    fun <T> write(block:(SQLiteDatabase)->T): T {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val result=block(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
}
