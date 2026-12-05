package pl.cherryjuice.otc.issuer

import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

/** Explicit v1 interoperability choice, pending backend agreement. */
object WalletCertificates : WalletCertificateMessage {
    override fun encode(unsignedBody:Cbor.Dict):ByteArray=
        CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/WALLET-CERT/v1"),unsignedBody)))

    fun verify(cert:Cbor.Dict,network:Bytes,issuer:Bytes):Bytes {
        ProtocolSchema.validate(Type.WALLET_CERT,cert)
        require(cert[1].bytesValue()==network)
        val spki=cert[2].bytesValue()
        Ecdsa.publicKey(spki.copy())
        val body=record(*(0..4).map { cert[it] }.toTypedArray())
        require(Ecdsa.verify(issuer.copy(),encode(body),cert[5].bytesValue().copy()))
        return ProtocolIds.walletId(spki)
    }
}
data class WalletIdentity(val alias:String,val cert:Cbor.Dict) {
    val spki get()=cert[2].bytesValue()
    val walletId get()=ProtocolIds.walletId(spki)
}
