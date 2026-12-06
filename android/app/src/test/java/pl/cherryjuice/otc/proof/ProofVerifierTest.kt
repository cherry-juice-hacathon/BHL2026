package pl.cherryjuice.otc.proof

import org.junit.Assert.*
import org.junit.Test
import org.bouncycastle.asn1.*
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Date
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.protocol.*

/** Synthetic issuer and attestation root, deliberately never used on physical wallets. */
class ProofVerifierTest {
    private fun pair()=KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private fun id(n:Int)=Bytes.of(ByteArray(32){n.toByte()})
    private fun spki(key:KeyPair)=Bytes.of(key.public.encoded)
    private fun sign(key:KeyPair,message:ByteArray):Bytes=Bytes.of(Ecdsa.normalize(Signature.getInstance("SHA256withECDSA").run {
        initSign(key.private); update(message); sign()
    }))
    private fun b(v:Bytes)=Cbor.Bstr(v)
    private fun encode(v:Cbor)=CborCodec.encode(v)
    private fun i(n:Int)=ASN1Integer(n.toLong())
    private fun tag(n:Int,v:ASN1Encodable)=DERTaggedObject(true,n,v)
    private fun table(values:Map<Bytes,Cbor>)=Cbor.Dict(values.mapKeys { b(it.key) })
    private val now=System.currentTimeMillis()
    private val issuer=pair()
    private val rootKey=pair()
    private val rootName=X500Name("CN=Proof Test Root")
    private val root=JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(rootName,BigInteger.ONE,Date(now-86400000),
            Date(now+86400000),rootName,rootKey.public)
            .addExtension(Extension.basicConstraints,true,BasicConstraints(1))
            .addExtension(Extension.keyUsage,true,KeyUsage(KeyUsage.keyCertSign))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(rootKey.private)))
    private val network=id(7)
    private val policyBody=record(uint(1),uint(20000),uint(8),uint(50000),uint(262144),uint(128),
        uint(8),uint(604800),uint(65536),uint(0))
    private val policyId=ProtocolIds.policyHash(policyBody)
    private val signedPolicy=record(policyBody,b(sign(issuer,ProtocolIds.policyMessage(policyId))))
    private val walletMessage=WalletCertificateMessage { body ->
        // Fixture convention only; actual issuer domain must be agreed before integration.
        encode(Cbor.Arr(listOf(Cbor.Text("OTC/TEST-WALLET-CERT/v1"),body)))
    }
    private val verifier=ProofVerifier(walletMessage)
    private val proofs=linkedMapOf<Bytes,Cbor>()
    private val certs=linkedMapOf<Bytes,Cbor>()
    private val bindings=linkedMapOf<Bytes,Cbor>()
    private val wallets=linkedMapOf<Bytes,Cbor>()
    private val offers=linkedMapOf<Bytes,Cbor>()
    private val mints=linkedMapOf<Bytes,Cbor>()
    private var serial=2L
    private val walletA=pair()
    private val walletB=pair()
    private val aid=ProtocolIds.walletId(spki(walletA))
    private val bid=ProtocolIds.walletId(spki(walletB))
    private fun trust(revoked:Set<Bytes> = emptySet(), quarantine:Set<Bytes> = emptySet(),
                      newKeys:Boolean=true,version:ULong=1uL)=ProofTrust(network,spki(issuer),signedPolicy,
        AttestationPolicy(setOf(root),listOf(ModelRule(ModelProfile("fixture","phone",HardwareProfile.TEE),newKeys,true,UsageLimitEvidence.ATTESTED)),
            minOsPatch=202601),revoked,quarantine,version)

    private fun register(key:KeyPair): Cbor.Dict {
        val fields=listOf(uint(1),b(network),b(spki(key)),uint(1),Cbor.Text("fixture"))
        val cert=record(*(fields+b(sign(issuer,walletMessage.encode(record(*fields.toTypedArray()))))).toTypedArray())
        wallets[ProtocolIds.walletId(spki(key))]=cert
        return cert
    }

    private fun coinKey(key:KeyPair, wallet:KeyPair, challenge:Bytes, amount:ULong):Output {
        val boot=DERSequence(arrayOf<ASN1Encodable>(DEROctetString(ByteArray(32)),ASN1Boolean.TRUE,
            ASN1Enumerated(0),DEROctetString(ByteArray(32))))
        val hw=DERSequence(arrayOf<ASN1Encodable>(tag(1,DERSet(i(2))),tag(2,i(3)),tag(3,i(256)),tag(5,DERSet(i(4))),
            tag(10,i(1)),tag(405,i(1)),tag(702,i(0)),tag(704,boot),tag(706,i(202601)),
            tag(710,DEROctetString("fixture".toByteArray())),tag(717,DEROctetString("phone".toByteArray()))))
        val description=DERSequence(arrayOf<ASN1Encodable>(i(300),ASN1Enumerated(1),i(300),ASN1Enumerated(1),
            DEROctetString(challenge.copy()),DEROctetString(ByteArray(0)),DERSequence(),hw))
        val leaf=JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(rootName,BigInteger.valueOf(serial++),Date(now-86400000),
                Date(now+86400000),X500Name("CN=Fixture Coin"),key.public)
                .addExtension(Extension.basicConstraints,true,BasicConstraints(false))
                .addExtension(Extension.keyUsage,true,KeyUsage(KeyUsage.digitalSignature))
                .addExtension(ASN1ObjectIdentifier(AttestationVerifier.OID),false,description)
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(rootKey.private)))
        val hashes=listOf(leaf,root).map { cert ->
            val der=Bytes.of(cert.encoded)
            ProtocolIds.certHash(der).also { certs[it]=b(der) }
        }
        val proof=KeyProof(spki(key),hashes,challenge).toCbor()
        val pid=ProtocolIds.proofId(proof)
        proofs[pid]=proof
        val wid=ProtocolIds.walletId(spki(wallet))
        val binding=record(uint(1),b(network),b(spki(key)),b(pid),b(wid),b(challenge))
        bindings[pid]=record(binding,b(sign(wallet,ProtocolIds.bindingMessage(binding))))
        return Output(amount,spki(key),pid,wid)
    }

    private data class Fixture(val input:Bytes,val inputKey:KeyPair,val mintId:Bytes,
                               val body:TxBody,val expected:ExpectedPayment)
    private fun fixture():Fixture {
        register(walletA)
        val certB=register(walletB)
        val inputKey=pair()
        val minted=coinKey(inputKey,walletA,id(10),10000uL)
        val mint=MintBody(network,ProtocolIds.keyId(spki(issuer)),id(11),MintKind.ISSUE,id(0),policyId,listOf(minted))
        val mid=ProtocolIds.mintId(mint.toCbor())
        mints[mid]=Mint(mint,sign(issuer,ProtocolIds.mintMessage(mid))).toCbor()
        val input=ProtocolIds.coinId(mid,0uL)
        val ctx=record(b(id(12)),b(id(13)),Cbor.Text("1234"),Cbor.Text("A"),Cbor.Text("B"))
        val sid=ProtocolIds.sessionId(id(12),id(13),"1234","A","B")
        val receiver=coinKey(pair(),walletB,id(14),3000uL)
        val change=coinKey(pair(),walletA,id(15),7000uL)
        val ob=OfferBody(network,sid,receiver.amount,id(16),receiver.ownerSpki,receiver.attestationHash,bid).toCbor()
        val oid=ProtocolIds.offerId(ob)
        offers[oid]=record(ob,certB,b(sign(walletB,ProtocolIds.offerMessage(oid))))
        val tx=TxBody(network,oid,id(17),policyId,listOf(input),listOf(receiver,change))
        return Fixture(input,inputKey,mid,tx,ExpectedPayment(aid,bid,ob,ctx,id(14),id(15)))
    }
    private fun bundle()=encode(record(table(mints),table(emptyMap()),table(offers),table(proofs),table(certs),
        table(bindings),table(wallets),table(mapOf(policyId to signedPolicy))))
    private fun signed(f:Fixture):ByteArray {
        val txid=ProtocolIds.txId(f.body)
        return encode(Transaction(f.body,listOf(Witness(f.input,sign(f.inputKey,ProtocolIds.spendMessage(txid,f.input))))).toCbor())
    }
    private fun receipt(f:Fixture):ByteArray {
        val txid=ProtocolIds.txId(f.body)
        val body=record(uint(1),b(network),f.expected.originalSession,b(txid),b(ProtocolIds.coinId(txid,0uL)),
            b(f.body.offerId),b(aid),b(bid))
        return encode(record(body,b(sign(walletB,ProtocolIds.readyMessage(body)))))
    }
    private fun state(held:ULong=0uL,reserved:ULong=0uL,known:Map<Bytes,SignedSpend> = emptyMap())=
        LocalAcceptanceState(held,reserved,emptySet(),null,true,known)
    private fun rejects(block:()->Unit) {
        try { block(); fail("Expected rejection") } catch (_:Exception) {}
    }

    @Test fun fullPrepareReadyFinalAndCurrentAcceptance() {
        val f=fixture(); val payload=bundle()
        val prepare=verifier.prepare(payload,encode(f.body.toCbor()),f.expected,trust())
        assertEquals(GraphMode.PREPARE,prepare.mode)
        assertTrue(prepare.signedSpends.isEmpty())
        val final=verifier.finalizePayment(payload,signed(f),receipt(f),f.expected,trust())
        assertEquals(3000uL,final.receiverCoin!!.output.amount)
        assertEquals(1,final.signedSpends.size)
        assertEquals(AcceptanceResult.Allowed,verifier.checkCurrentAcceptance(final,trust(),state(),final.bundleBytes+16))
        assertTrue(verifier.checkCurrentAcceptance(final,trust(),state(48000uL),final.bundleBytes+16) is AcceptanceResult.Rejected)
        assertTrue(verifier.checkCurrentAcceptance(final,trust(revoked=setOf(bid)),state(),final.bundleBytes+16) is AcceptanceResult.Rejected)
        assertTrue(verifier.checkCurrentAcceptance(final,trust(quarantine=setOf(f.input)),state(),final.bundleBytes+16) is AcceptanceResult.Rejected)
        assertTrue(verifier.checkCurrentAcceptance(final,trust(version=2uL),state(),final.bundleBytes+16) is AcceptanceResult.Rejected)
    }

    @Test fun storedReadyAllowsUnsignedContinuationButNotWithdrawnModel() {
        val f=fixture();val payload=bundle()
        val g=verifier.verifyPreparedIntent(payload,encode(f.body.toCbor()),receipt(f),f.expected,trust())
        assertEquals(GraphMode.PREPARE,g.mode)
        assertTrue(g.signedSpends.isEmpty())
        rejects { verifier.verifyPreparedIntent(payload,encode(f.body.toCbor()),receipt(f),f.expected,trust(newKeys=false)) }
    }

    @Test fun rejectsInflationMissingInputAndWrongChallenge() {
        val f=fixture(); val tx=f.body
        val inflated=TxBody(network,tx.offerId,tx.nonce,policyId,tx.inputs,
            listOf(tx.outputs[0],tx.outputs[1].copy(amount=7001uL)))
        rejects { verifier.prepare(bundle(),encode(inflated.toCbor()),f.expected,trust()) }
        val missing=TxBody(network,tx.offerId,tx.nonce,policyId,listOf(id(99)),tx.outputs)
        rejects { verifier.prepare(bundle(),encode(missing.toCbor()),f.expected,trust()) }
        rejects { verifier.prepare(bundle(),encode(tx.toCbor()),f.expected.copy(receiverChallenge=id(99)),trust()) }
        rejects { verifier.finalizePayment(bundle(),signed(f),receipt(f),f.expected,trust(newKeys=false)) }
    }

    @Test fun rejectsForgedMintAndReceipt() {
        val f=fixture(); val good=bundle()
        val badReceipt=receipt(f).also { it[it.lastIndex]=(it.last().toInt() xor 1).toByte() }
        rejects { verifier.finalizePayment(good,signed(f),badReceipt,f.expected,trust()) }
        val mint=mints.getValue(f.mintId).dict()
        mints[f.mintId]=record(mint[0],b(id(99)))
        rejects { verifier.prepare(bundle(),encode(f.body.toCbor()),f.expected,trust()) }
    }
}
