package pl.cherryjuice.otc.wallet

import android.database.sqlite.SQLiteDatabase
import pl.cherryjuice.otc.issuer.*

/** Shares the wallet SQLite write transaction boundary. No separate prefs or cache. */
class TrustStore internal constructor(private val db:WalletDatabase,private val verifier:TrustVerifier) {
    private fun load(d:SQLiteDatabase):VerifiedTrust?=d.one("SELECT package FROM trust_state WHERE id=1") {
        verifier.verify(it.getBlob(0),1024*1024)
    }
    fun initialized():Boolean=db.write { d -> load(d)!=null }
    fun current():VerifiedTrust=db.write { d -> requireNotNull(load(d)) { "Trust not initialized" } }
    fun accept(encoded:ByteArray):Boolean=db.write { d ->
        val old=load(d)
        val next=verifier.verify(encoded,old?.maxTrustBytes?:65536)
        if(old!=null) {
            if(next.snapshot.version==old.snapshot.version) {
                require(next.encoded==old.encoded) { "Conflicting trust version" }
                return@write false
            }
            require(next.snapshot.version>old.snapshot.version) { "Trust rollback" }
        }
        if(old==null) d.insertRow("trust_state","id" to 1,"package" to encoded)
        else d.update("trust_state",values("package" to encoded),"id=1",null)
        true
    }
}
