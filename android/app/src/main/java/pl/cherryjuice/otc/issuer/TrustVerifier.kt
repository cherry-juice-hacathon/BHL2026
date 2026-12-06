package pl.cherryjuice.otc.issuer

import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Locally provisioned pin and qualification rules. Never derive them from network responses. */
class IssuerConfig(val networkId:Bytes,val issuerSpki:Bytes,val minOsPatch:Int,
                   qualifiedModels:Set<ModelProfile>,val allowExperimental:Boolean=false) {
    val qualifiedModels=qualifiedModels.toSet()
    init { require(networkId.size==32 && minOsPatch>0); Ecdsa.publicKey(issuerSpki.copy()) }
}
data class VerifiedTrust internal constructor(val snapshot:ProofTrust,val encoded:Bytes,
    val maxTrustBytes:Int,val issuedAtSeconds:ULong,val staleAfterSeconds:ULong) {
    fun stale(nowSeconds:ULong):Boolean=nowSeconds>=issuedAtSeconds && nowSeconds-issuedAtSeconds>staleAfterSeconds
}

class TrustVerifier(private val config:IssuerConfig) {
    fun verify(encoded:ByteArray,maxBytes:Int=65536):VerifiedTrust {
        require(maxBytes in 1..1024*1024)
        val pkg=ProtocolSchema.decodeTrust(encoded,maxTrustBytes=maxBytes)
        val body=pkg[0].dict()
        require(body[1].bytesValue()==config.networkId)
        require(body[3].array().map { it.bytesValue() }==listOf(config.issuerSpki))
        val id=ProtocolIds.trustId(body)
        require(Ecdsa.verify(config.issuerSpki.copy(),ProtocolIds.trustMessage(id),pkg[1].bytesValue().copy()))
        val signed=body[5].dict()
        val policy=signed[0].dict()
        require(Ecdsa.verify(config.issuerSpki.copy(),ProtocolIds.policyMessage(ProtocolIds.policyHash(policy)),signed[1].bytesValue().copy()))
        val limits=ProofPolicy.from(policy)
        require(limits.maxBundleBytes<=1024*1024)
        val maxTrust=policy[8].uintValue()
        require(maxTrust in 1uL..1048576uL)
        val skew=policy[9].uintValue()
        require(skew<=86400uL)
        fun sortedUnique(v:List<Cbor>) {
            val encodedKeys=v.map { Bytes.of(CborCodec.encode(it)) }
            require(encodedKeys.zipWithNext().all { (a,b)->a<b }) { "Unsorted or duplicate trust list" }
        }
        (4..10).filter { it!=5 }.forEach { sortedUnique(body[it].array()) }
        val factory=CertificateFactory.getInstance("X.509")
        val roots=body[4].array().map {
            val der=it.bytesValue().copy()
            val cert=factory.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            require(cert.encoded.contentEquals(der) && cert.basicConstraints>=0)
            cert
        }.toSet()
        require(roots.size==body[4].array().size)
        fun profile(v:Cbor)=HardwareProfile.entries.single { it.securityLevel.toULong()==v.uintValue() }
        fun usage(v:Cbor)=when(v.uintValue()){1uL->UsageLimitEvidence.ATTESTED;2uL->UsageLimitEvidence.SOFTWARE_ENFORCED;else->error("Unknown usage policy")}
        val rules=body[6].array().flatMap { item ->
            val m=item.dict()
            sortedUnique(m[2].array())
            m[2].array().map {
                val model=ModelProfile(m[0].textValue(),m[1].textValue(),profile(it))
                if(m.values.size==6) ModelRule(model,m[3].uintValue()==1uL,m[5].uintValue()==1uL,usage(m[4]),m[5].uintValue()==1uL && model in config.qualifiedModels)
                else ModelRule(model,m[3].uintValue()==1uL,model in config.qualifiedModels)
            }
        }
        val serials=body[7].array().map {
            val raw=it.bytesValue().copy()
            require(raw.isNotEmpty() && raw[0]!=0.toByte())
            BigInteger(1,raw)
        }.toSet()
        val revoked=body[8].array().filter { it.dict().values.size==3 }.map {
            val m=it.dict();ModelProfile(m[0].textValue(),m[1].textValue(),profile(m[2]))
        }.toSet()
        val revokedVariants=body[8].array().filter { it.dict().values.size==4 }.map {
            val m=it.dict();ModelProfile(m[0].textValue(),m[1].textValue(),profile(m[2])) to usage(m[3])
        }.toSet()
        val attestation=AttestationPolicy(roots,rules,serials,revoked,config.minOsPatch,
            clockSkewMillis=skew.toLong()*1000L,allowExperimental=config.allowExperimental,revokedVariants=revokedVariants)
        val snapshot=ProofTrust(config.networkId,config.issuerSpki,signed,attestation,
            body[9].array().map { it.bytesValue() }.toSet(),body[10].array().map { it.bytesValue() }.toSet(),body[0].uintValue())
        return VerifiedTrust(snapshot,Bytes.of(encoded),maxTrust.toInt(),body[2].uintValue(),policy[7].uintValue())
    }
}
