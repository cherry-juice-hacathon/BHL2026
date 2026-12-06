package pl.cherryjuice.otc.ui

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import kotlinx.coroutines.*
import org.bouncycastle.asn1.*
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.Ecdsa
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.*
import java.security.spec.ECGenParameterSpec
import java.util.UUID

internal enum class CheckState { PASS, FAIL, INFO, UNKNOWN }
internal data class HardwareCheck(val label:String, val state:CheckState, val detail:String)
internal data class ProfileReport(val profile:HardwareProfile, val checks:List<HardwareCheck>) {
    val usageLimit get()=checks.firstOrNull { it.label=="Limit jednego użycia (405)" }?.let {
        when(it.state) { CheckState.PASS -> UsageLimitEvidence.ATTESTED; CheckState.INFO -> UsageLimitEvidence.SOFTWARE_ENFORCED; else -> UsageLimitEvidence.INVALID }
    } ?: UsageLimitEvidence.INVALID
    val compatible get()=usageLimit.accepted &&
        checks.none { it.state==CheckState.FAIL || it.state==CheckState.UNKNOWN }
}
internal data class CompatibilityReport(val declarations:List<HardwareCheck>, val profiles:List<ProfileReport>) {
    val selectedReport get()=profiles.filter { it.compatible }.sortedWith(compareBy<ProfileReport> { it.usageLimit != UsageLimitEvidence.ATTESTED }.thenByDescending { it.profile.securityLevel }).firstOrNull()
    val selected get()=selectedReport?.profile
    val softwareFallback get()=selectedReport?.usageLimit==UsageLimitEvidence.SOFTWARE_ENFORCED
}

/** Read-only inspection of Android declarations and a disposable key's signed attestation.
 * No signing operations, biometric prompts or runtime exhaustion tests. The issuer still
 * independently verifies pinned roots, policy, revocations and each actual coin key.
 */
internal class AttestationPreflight(private val context:Context, private val secureLock:Boolean,
                                    private val minPatch:Int) {
    suspend fun inspect():CompatibilityReport=withContext(Dispatchers.IO) {
        val declarations=declarations()
        val reports=mutableListOf<ProfileReport>()
        if(secureLock) {
            for(profile in listOf(HardwareProfile.STRONGBOX,HardwareProfile.TEE)) {
                ensureActive()
                val report=inspectProfile(profile)
                reports.add(report)
                if(report.compatible && report.usageLimit==UsageLimitEvidence.ATTESTED)break
            }
        }
        CompatibilityReport(declarations,reports)
    }

    private fun declarations():List<HardwareCheck> {
        val pm=context.packageManager
        return listOf(
            HardwareCheck("Blokada ekranu",if(secureLock)CheckState.PASS else CheckState.FAIL,
                if(secureLock)"Aktywna" else "Ustaw PIN, wzór lub hasło"),
            feature(pm,"StrongBox — flaga Androida",PackageManager.FEATURE_STRONGBOX_KEYSTORE),
            feature(pm,"Jednorazowe klucze — flaga Androida",PackageManager.FEATURE_KEYSTORE_SINGLE_USE_KEY),
            feature(pm,"Klucze z limitem użyć — flaga Androida",PackageManager.FEATURE_KEYSTORE_LIMITED_USE_KEY))
    }
    private fun feature(pm:PackageManager,label:String,feature:String):HardwareCheck {
        val present=pm.hasSystemFeature(feature)
        return HardwareCheck(label,if(present)CheckState.PASS else CheckState.INFO,if(present)"Zadeklarowana przez system; nie jest dowodem sprzętowego limitu" else "Brak deklaracji (nie przesądza o atestacji)")
    }

    suspend fun inspectProfile(profile:HardwareProfile):ProfileReport=withContext(Dispatchers.IO) {
        val rows=mutableListOf<HardwareCheck>()
        fun add(label:String,ok:Boolean,detail:String) {
            rows.add(HardwareCheck(label,if(ok)CheckState.PASS else CheckState.FAIL,detail))
        }
        if(!secureLock) {
            add("Blokada ekranu",false,"Brak bezpiecznej blokady")
            return@withContext ProfileReport(profile,rows)
        }
        val alias="otc-preflight-tags-"+UUID.randomUUID()
        val challenge=ByteArray(32).also { SecureRandom().nextBytes(it) }
        var ks:KeyStore?=null
        try {
            val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks=store
            val pair=KeyPairGenerator.getInstance("EC","AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setIsStrongBoxBacked(profile==HardwareProfile.STRONGBOX)
                    .setMaxUsageCount(1)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .setInvalidatedByBiometricEnrollment(false)
                    .setAttestationChallenge(challenge)
                    .setDevicePropertiesAttestationIncluded(true)
                    .build())
            }.generateKeyPair()
            add("Generowanie klucza",true,"Klucz tymczasowy; bez podpisywania")
            val info=KeyFactory.getInstance("EC","AndroidKeyStore").getKeySpec(store.getKey(alias,null) as PrivateKey,KeyInfo::class.java)
            add("Poziom bezpieczeństwa KeyInfo",info.securityLevel==profile.securityLevel,
                "Odczyt: "+info.securityLevel+", oczekiwano: "+profile.securityLevel)
            add("Autoryzacja użytkownika",info.isUserAuthenticationRequired,"Wymagana dla klucza: "+info.isUserAuthenticationRequired)
            val chain=requireNotNull(store.getCertificateChain(alias)).map { it as X509Certificate }
            val leaf=chain.asReversed().firstOrNull { it.getExtensionValue(AttestationVerifier.OID)!=null }
            val bound=leaf!=null && leaf==chain.firstOrNull() && leaf.basicConstraints<0 &&
                leaf.publicKey.encoded.contentEquals(pair.public.encoded)
            add("Atestacja Androida",bound,if(bound)"Rozszerzenie X.509 powiązane z kluczem" else "Brak prawidłowej atestacji klucza")
            val pathOk=runCatching {
                require(chain.size in 2..32 && chain.distinct().size==chain.size && bound)
                val root=chain.last()
                require(root.basicConstraints>=0)
                val factory=CertificateFactory.getInstance("X.509")
                val params=PKIXParameters(setOf(TrustAnchor(root,null))).apply { isRevocationEnabled=false }
                CertPathValidator.getInstance("PKIX").validate(factory.generateCertPath(chain.dropLast(1)),params)
            }.isSuccess
            add("Łańcuch certyfikatów",pathOk,if(pathOk)"Poprawna ścieżka lokalna; zaufanie emitenta jeszcze niesprawdzone" else "Niepoprawna ścieżka certyfikatów")
            val keyOk=runCatching { Ecdsa.publicKey(pair.public.encoded) }.isSuccess
            add("Klucz publiczny P-256",keyOk,if(keyOk)"Poprawny SPKI" else "Nieprawidłowy SPKI")
            if(bound) {
                val ext=requireNotNull(leaf!!.getExtensionValue(AttestationVerifier.OID))
                val desc=ASN1Sequence.getInstance(ASN1OctetString.getInstance(ASN1Primitive.fromByteArray(ext)).octets)
                rows.addAll(inspectDescription(desc,challenge,profile,minPatch))
            } else rows.add(HardwareCheck("Tagi atestacji",CheckState.UNKNOWN,"Nie można odczytać bez atestacji"))
        } catch(e:java.util.concurrent.CancellationException) { throw e }
        catch(e:Exception) {
            rows.add(HardwareCheck("Odczyt zabezpieczeń",CheckState.FAIL,
                (e.javaClass.simpleName+": "+(e.message?:"brak szczegółów")).replace(Regex("[\\r\\n]")," ").take(180)))
            rows.add(HardwareCheck("Pozostałe wymagania",CheckState.UNKNOWN,"Nie sprawdzono po błędzie odczytu"))
        } finally {
            try { ks?.deleteEntry(alias) } catch(e:Exception) {
                rows.add(HardwareCheck("Usunięcie klucza tymczasowego",CheckState.FAIL,e.javaClass.simpleName))
            }
        }
        ProfileReport(profile,rows.toList())
    }

    companion object {
        internal fun inspectDescription(desc:ASN1Sequence,challenge:ByteArray,profile:HardwareProfile,
                                        minPatch:Int):List<HardwareCheck> {
            val rows=mutableListOf<HardwareCheck>()
            fun row(label:String,ok:Boolean,detail:String) {
                rows.add(HardwareCheck(label,if(ok)CheckState.PASS else CheckState.FAIL,detail))
            }
            if(desc.size()!=8)return listOf(HardwareCheck("Format atestacji",CheckState.FAIL,"Oczekiwano 8 pól"))
            fun number(value:ASN1Encodable)=ASN1Integer.getInstance(value).intValueExact()
            fun level(index:Int)=runCatching { ASN1Enumerated.getInstance(desc.getObjectAt(index)).intValueExact() }.getOrNull()
            val att=level(1);val km=level(3)
            row("Poziom atestacji i KeyMint",att==profile.securityLevel&&km==profile.securityLevel,
                "Atestacja: "+att+", KeyMint: "+km+", oczekiwano: "+profile.securityLevel)
            rows.add(HardwareCheck("Wersje atestacji / KeyMint",CheckState.INFO,
                runCatching { number(desc.getObjectAt(0)).toString()+" / "+number(desc.getObjectAt(2)) }.getOrDefault("Nieznane")))
            row("Wyzwanie atestacyjne",runCatching {
                ASN1OctetString.getInstance(desc.getObjectAt(4)).octets.contentEquals(challenge)
            }.getOrDefault(false),"Powiązanie ze świeżym wyzwaniem")
            fun tags(index:Int):Map<Int,ASN1Primitive> {
                val seq=ASN1Sequence.getInstance(desc.getObjectAt(index))
                val out=linkedMapOf<Int,ASN1Primitive>()
                for(i in 0 until seq.size()) {
                    val tag=ASN1TaggedObject.getInstance(seq.getObjectAt(i))
                    require(tag.tagClass==BERTags.CONTEXT_SPECIFIC&&tag.isExplicit)
                    require(out.put(tag.tagNo,tag.explicitBaseObject.toASN1Primitive())==null)
                }
                return out
            }
            val sw=runCatching { tags(6) }.getOrNull()
            val hw=runCatching { tags(7) }.getOrNull()
            if(sw==null||hw==null) {
                row("Listy tagów",false,"Nieprawidłowy format lub powtórzony tag")
                return rows+HardwareCheck("Parametry klucza",CheckState.UNKNOWN,"Nie można wiarygodnie odczytać list")
            }
            row("Listy tagów",(sw.keys intersect hw.keys).isEmpty(),"Brak zduplikowanych autoryzacji sprzętowych i programowych")
            fun required(tag:Int,label:String,expected:String,valid:(ASN1Primitive)->Boolean) {
                val value=hw[tag]
                val ok=value!=null && runCatching { valid(value) }.getOrDefault(false) && tag !in sw
                val detail=when {
                    tag in sw -> "Tag "+tag+" w liście programowej; wymagany sprzętowo"
                    value==null -> "Brak tagu "+tag+" w liście sprzętowej"
                    ok -> expected
                    else -> "Tag "+tag+" ma nieprawidłową wartość"+(if(value is ASN1Integer) " ("+value.value+")" else "")+"; wymagane: "+expected
                }
                row(label,ok,detail)
            }
            fun integer(tag:Int,label:String,expected:Int) =
                required(tag,label,expected.toString()) { number(it)==expected }
            fun one(tag:Int,label:String,expected:Int) =
                required(tag,label,"Wartość "+expected) { val set=ASN1Set.getInstance(it);set.size()==1&&number(set.getObjectAt(0))==expected }
            val limit=UsageLimitParser.classify(desc.getObjectAt(6),desc.getObjectAt(7))
            rows.add(HardwareCheck("Limit jednego użycia (405)",when(limit) {
                UsageLimitEvidence.ATTESTED -> CheckState.PASS
                UsageLimitEvidence.SOFTWARE_ENFORCED -> CheckState.INFO
                else -> CheckState.FAIL
            },when(limit) {
                UsageLimitEvidence.ATTESTED -> "usageCountLimit = 1 (sprzętowo)"
                UsageLimitEvidence.SOFTWARE_ENFORCED -> "usageCountLimit = 1 (lista programowa); obniżona odporność na podwójne wydanie"
                UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED -> "Brak tagu 405"
                UsageLimitEvidence.INVALID -> "Nieprawidłowy lub powtórzony tag 405"
            }))
            one(1,"Przeznaczenie klucza (1)",2)
            integer(2,"Algorytm EC (2)",3)
            integer(3,"Długość klucza (3)",256)
            one(5,"SHA-256 (5)",4)
            integer(10,"Krzywa P-256 (10)",1)
            integer(702,"Pochodzenie GENERATED (702)",0)
            required(704,"Verified Boot / blokada bootloadera (704)","Verified, bootloader zablokowany") {
                val boot=ASN1Sequence.getInstance(it)
                boot.size() in 3..4 && ASN1Boolean.getInstance(boot.getObjectAt(1)).isTrue &&
                    ASN1Enumerated.getInstance(boot.getObjectAt(2)).intValueExact()==0
            }
            required(706,"Poprawki bezpieczeństwa OS (706)","co najmniej "+minPatch) { number(it)>=minPatch }
            for((tag,label) in listOf(710 to "Producent (710)",717 to "Model (717)")) {
                required(tag,label,"Obecny identyfikator urządzenia") {
                    val raw=ASN1OctetString.getInstance(it).octets
                    raw.size in 1..256 && Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString().isNotBlank()
                }
            }
            rows.add(HardwareCheck("Tagi sprzętowe",CheckState.INFO,hw.keys.sorted().joinToString(", ")))
            rows.add(HardwareCheck("Tagi programowe",CheckState.INFO,sw.keys.sorted().joinToString(", ")))
            return rows
        }
    }
}
