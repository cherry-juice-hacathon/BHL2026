package pl.cherryjuice.otc.wallet

import android.content.Context
import pl.cherryjuice.otc.issuer.*
import pl.cherryjuice.otc.proof.ProofVerifier
import pl.cherryjuice.otc.protocol.*
import java.security.KeyStore

/** Opens one wallet with a locally pinned issuer, stored cert and shared trust/database. */
class WalletRuntime(context:Context,val config:IssuerConfig,val identity:WalletIdentity):AutoCloseable {
    private val id=WalletCertificates.verify(identity.cert,config.networkId,config.issuerSpki)
    private fun localSpki(alias:String):Bytes? {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getCertificate(alias)?.publicKey?.encoded?.let(Bytes::of)
    }
    private val db=WalletDatabase(context,"otc-"+config.networkId.hex()+"-"+id.hex()+".db")
    val trust=TrustStore(db,TrustVerifier(config))
    val verifier=ProofVerifier(WalletCertificates)
    val wallet=WalletRepository(db,config.networkId,id,verifier,{ trust.current().snapshot },::localSpki)
    init {
        require(identity.alias.startsWith("otc-wallet-") && localSpki(identity.alias)==identity.spki)
        wallet.recoverInterruptedSigning()
    }
    override fun close()=wallet.close()
}
