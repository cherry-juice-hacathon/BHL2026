package pl.cherryjuice.otc.issuer

import android.content.Context
import android.util.Base64
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.attestation.AttestationVerifier
import pl.cherryjuice.otc.attestation.UsageLimitEvidence
import pl.cherryjuice.otc.crypto.KeystoreManager
import java.security.KeyStore
import pl.cherryjuice.otc.crypto.WalletKeyStore
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

/** One explicit demo wallet. Configuration is not inferred from a peer or HTTP response. */
data class SetupConfig(val url:String,val networkId:Bytes,val issuerSpki:Bytes,val pseudonym:String,
                       val profile:HardwareProfile,val minOsPatch:Int,val experimental:Boolean) {
    init { require(pseudonym.isNotBlank() && pseudonym.toByteArray().size<=128);IssuerHttpClient(url) }
    fun issuerConfig()=IssuerConfig(networkId,issuerSpki,minOsPatch,emptySet(),experimental)
}

class LocalSetup(context:Context) {
    private val app=context.applicationContext
    private val prefs=app.getSharedPreferences("otc-setup-v1",Context.MODE_PRIVATE)
    private val keys=WalletKeyStore(app)
    private fun enc(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.NO_WRAP)
    private fun dec(s:String)=Base64.decode(s,Base64.DEFAULT)
    fun config():SetupConfig? {
        val url=prefs.getString("url",null)?:return null
        return SetupConfig(url,Bytes.of(dec(requireNotNull(prefs.getString("network",null)))),
            Bytes.of(dec(requireNotNull(prefs.getString("issuer",null)))),requireNotNull(prefs.getString("name",null)),
            HardwareProfile.valueOf(requireNotNull(prefs.getString("profile",null))),prefs.getInt("patch",0),
            prefs.getBoolean("experimental",false))
    }
    fun configure(c:SetupConfig) {
        c.issuerConfig()
        val old=config()
        require(old==null || old==c) { "Changing an existing wallet configuration is not supported" }
        if(old!=null)return
        check(prefs.edit().putString("url",c.url).putString("network",enc(c.networkId.copy()))
            .putString("issuer",enc(c.issuerSpki.copy())).putString("name",c.pseudonym)
            .putString("profile",c.profile.name).putInt("patch",c.minOsPatch)
            .putBoolean("experimental",c.experimental).commit())
    }
    fun open():WalletRuntime? {
        val c=config()?:return null
        val alias=prefs.getString("alias",null)?:return null
        val cert=prefs.getString("cert",null)?:return null
        val initial=prefs.getString("initial_trust",null)?:return null
        val runtime=WalletRuntime(app,c.issuerConfig(),WalletIdentity(alias,decode(dec(cert))))
        try {
            // Recover only an incomplete bootstrap. Never replace a newer persisted trust package.
            if(!runtime.trust.initialized()) runtime.trust.accept(dec(initial))
            return runtime
        } catch(e:Exception) { runtime.close();throw e }
    }
    /** Provisional endpoint contract: exact fields are documented in android/issuer-contract.md. */
    suspend fun register(checkLocal: suspend (HardwareProfile)->Boolean):WalletRuntime=withContext(Dispatchers.IO) {
        registrationStep(RegistrationStep.STORAGE){open()}?.let { return@withContext it }
        val c=requireNotNull(config());val client=IssuerHttpClient(c.url)
        val (alias,spki)=registrationStep(RegistrationStep.IDENTITY) {
            val a=prefs.getString("alias",null)?:keys.generate().alias.also {
                check(prefs.edit().putString("alias",it).commit())
            }
            a to Bytes.of(keys.publicKey(a))
        }
        val challenge=registrationStep(RegistrationStep.CHALLENGE) {
            val response=decode(client.registrationChallenge(record(b(c.networkId),b(spki),Cbor.Text(c.pseudonym))))
            require(response.values.keys==setOf(uint(0)))
            response[0].bytesValue().also { require(it.size==32) }
        }
        // Obtain and verify trust before asking the issuer to create a wallet.
        val verified=registrationStep(RegistrationStep.TRUST) {
            TrustVerifier(c.issuerConfig()).verify(IssuerSync.unwrapTrust(client.trust(record())))
        }
        // The local check is provisional. Final selection must pass the actual issuer policy,
        // pinned roots, model permission, verified boot, patch floor and current revocations.
        require(prefs.getString("cert",null)==null && prefs.getString("initial_trust",null)==null) {
            "Incomplete stored wallet certificate; refusing to change its profile"
        }
        val manager=KeystoreManager(app,AttestationVerifier(verified.snapshot.attestationPolicy))
        val failures=linkedMapOf<HardwareProfile,String>()
        // Best effort, challenge-bound diagnostics. Never change activation outcome on audit failure.
        suspend fun reportFailure(profile:HardwareProfile,code:String,proof:pl.cherryjuice.otc.attestation.KeyAttestation?) {
            try {
                fun deviceText(value:String):String=value.take(32).ifBlank { "unknown" }
                val evidence=proof?.let { record(bytes(it.spki),Cbor.Arr(it.chainDer.map { der->bytes(der) })) }
                val body=record(b(c.networkId),b(spki),b(challenge),uint(profile.securityLevel),Cbor.Text(code),
                    Cbor.Text(deviceText(android.os.Build.BRAND)),Cbor.Text(deviceText(android.os.Build.MODEL)),
                    Cbor.Arr(listOfNotNull(evidence)))
                val sig=keys.sign(alias,CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/REGISTER-DIAGNOSTIC/v1"),body))))
                client.registrationDiagnostic(record(body,bytes(sig)))
            } catch(e:java.util.concurrent.CancellationException) { throw e }
            catch(_:Exception) { /* Network or audit failure must not mask the real local error. */ }
        }
        var selected:pl.cherryjuice.otc.crypto.CoinKey?=null
        var fallback:pl.cherryjuice.otc.crypto.CoinKey?=null
        for(profile in listOf(HardwareProfile.STRONGBOX,HardwareProfile.TEE)) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            var observed:pl.cherryjuice.otc.attestation.KeyAttestation?=null
            try {
                val disposable=manager.generateCoinKey(challenge.copy(),profile) { observed=it }
                // Disposable public attestation only; never funded or signed with.
                KeyStore.getInstance("AndroidKeyStore").apply { load(null);deleteEntry(disposable.alias) }
                if(!checkLocal(profile)) {
                    failures[profile]="Lokalna kontrola klucza nie powiodła się."
                    reportFailure(profile,"LOCAL_CHECK_FAILED",observed)
                    continue
                }
                if(disposable.attestation.usageLimit==UsageLimitEvidence.ATTESTED) {
                    selected=disposable
                    break
                }
                if(fallback==null)fallback=disposable
            } catch(e:Exception) {
                if(e is java.util.concurrent.CancellationException)throw e
                failures[profile]=RegistrationErrors.profileReason(e)
                reportFailure(profile,RegistrationErrors.diagnosticCode(e,observed!=null),observed)
            }
        }
        val candidate=selected?:fallback
        check(prefs.edit().putString("issuer_profile_check",failures.entries.joinToString(";"){it.key.name+":"+it.value}).commit())
        if(candidate==null)throw RegistrationErrors.profileFailure(failures)
        val profile=candidate.attestation.identity.profile
        val evidence=record(bytes(candidate.proof.spki),Cbor.Arr(candidate.proof.chainDer.map { bytes(it) }))
        val body=record(b(c.networkId),b(spki),Cbor.Text(c.pseudonym),b(challenge),evidence)
        val sig=registrationStep(RegistrationStep.IDENTITY) {
            keys.sign(alias,CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/REGISTER-ATTESTED/v1"),body))))
        }
        val registered=registrationStep(RegistrationStep.REGISTER) {
            decode(client.register(record(body,bytes(sig)))).also {
                require(it.values.keys==setOf(uint(0),uint(1)))
            }
        }
        val (cert,trust)=registrationStep(RegistrationStep.TRUST) {
            val cert=registered[0].dict();val trust=registered[1].bytesValue().copy()
            require(WalletCertificates.verify(cert,c.networkId,c.issuerSpki)==ProtocolIds.walletId(spki))
            require(cert[2].bytesValue()==spki && cert[4].textValue()==c.pseudonym)
            val latest=TrustVerifier(c.issuerConfig()).verify(trust)
            require(latest.snapshot.version>=verified.snapshot.version)
            require(latest.snapshot.attestationPolicy.permits(candidate.attestation.identity,pl.cherryjuice.otc.attestation.ProofAge.NEW_KEY,candidate.attestation.usageLimit)) {
                "Model/profile no longer eligible"
            }
            require(ProtocolIds.walletId(spki) !in latest.snapshot.revokedWallets)
            cert to trust
        }
        // The profile can change only before initial wallet activation. Existing wallets are never
        // switched to a different profile or have their coins/aliases regenerated.
        registrationStep(RegistrationStep.STORAGE) {
            check(prefs.edit().putString("profile",profile.name).putString("cert",enc(encode(cert)))
                .putString("initial_trust",enc(trust)).commit())
            requireNotNull(open())
        }
    }

    internal fun pendingTopup():PendingTopup? {
        val id=prefs.getString("payu_topup_id",null)?:return null
        return PendingTopup(Bytes.of(dec(id)),requireNotNull(prefs.getString("payu_topup_amount",null)).toULong())
    }
    internal fun beginTopup(amount:ULong):PendingTopup {
        require(amount>0uL && pendingTopup()==null && pendingMint()==null)
        val pending=PendingTopup(ProtocolIds.nonce(),amount)
        check(prefs.edit().putString("payu_topup_id",enc(pending.id.copy()))
            .putString("payu_topup_amount",amount.toString()).commit())
        return pending
    }
    internal fun clearTopup() {
        check(prefs.edit().remove("payu_topup_id").remove("payu_topup_amount").commit())
    }

    internal fun pendingMint():Pair<String,ByteArray>? {
        val request=prefs.getString("mint_request",null)?:return null
        return requireNotNull(prefs.getString("mint_alias",null)) to dec(request)
    }
    internal fun persistMint(alias:String,request:ByteArray) {
        require(pendingMint()==null)
        check(prefs.edit().putString("mint_alias",alias).putString("mint_request",enc(request)).commit())
    }
    internal fun clearMint() {
        check(prefs.edit().remove("mint_alias").remove("mint_request").commit())
    }
}
