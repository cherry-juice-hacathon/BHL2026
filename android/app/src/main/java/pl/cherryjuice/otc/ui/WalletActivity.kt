package pl.cherryjuice.otc.ui

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.provider.Settings
import android.text.TextWatcher
import android.text.Editable
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.View
import android.widget.*
import kotlinx.coroutines.*
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.debug.MainActivity
import pl.cherryjuice.otc.issuer.*
import pl.cherryjuice.otc.payment.*
import pl.cherryjuice.otc.protocol.Bytes
import pl.cherryjuice.otc.transport.*
import pl.cherryjuice.otc.wallet.*
import kotlin.coroutines.resume

/**
 * Functional Polish demo shell, separate from the hardware diagnostics screen.
 * No fake balance, mint, ACK or settlement success states.
 */
class WalletActivity:Activity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var setup:LocalSetup
    private var runtime:WalletRuntime?=null
    private var work:Job?=null
    private var radio:NearbyTransport?=null
    private var permissionRequest:CancellableContinuation<Boolean>?=null
    private lateinit var root:LinearLayout
    private lateinit var status:TextView
    private val buttons=mutableListOf<Button>()
    // Visual tokens from ui-design/00-design-system and 01-portfel.
    private val navy=Color.rgb(20,35,75)
    private val blue=Color.rgb(53,78,219)
    private val ink=Color.rgb(18,27,50)
    private val lightBg=Color.rgb(241,244,250)
    private val pale=Color.rgb(211,223,255)
    private val green=Color.rgb(8,125,97)
    private val amber=Color.rgb(163,91,16)
    private val darkCard=Color.rgb(34,49,89)
    private var light=false
    private val foreground get()=if(light)ink else Color.WHITE
    private val muted get()=if(light)Color.rgb(71,85,105) else pale
    private val accent get()=if(light)blue else Color.WHITE
    private enum class Step { WELCOME, HARDWARE, PROFILE, SECURITY, ISSUER }
    private var step=Step.WELCOME
    private var profileChoice:HardwareProfile?=null
    private var experimentalAccepted=false
    private var securityAccepted=false
    private var justRegistered=false
    private var returningFromSecurity=false
    private var draftName=""
    private var draftUrl=""
    private var draftNetwork=""
    private var draftIssuer=""
    private var draftPatch="202601"

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setup=LocalSetup(this)
        savedInstanceState?.let { state ->
            step=Step.entries.firstOrNull{it.name==state.getString("step")}?:Step.WELCOME
            profileChoice=HardwareProfile.entries.firstOrNull{it.name==state.getString("profile")}
            experimentalAccepted=state.getBoolean("experimental")
            securityAccepted=state.getBoolean("security")
            draftName=state.getString("name","")
            draftUrl=state.getString("url","")
            draftNetwork=state.getString("network","")
            draftIssuer=state.getString("issuer","")
            draftPatch=state.getString("patch","202601")
        }
        window.setDecorFitsSystemWindows(false)
        screen()
        text("UnplugPay",28f,bold=true)
        text("Portfel demonstracyjny OTC-TEST",14f,muted)
        status=text("Otwieranie portfela…",16f)
        work=scope.launch {
            try {
                runtime=withContext(Dispatchers.IO){setup.open()}
                render()
            } catch(e:Exception) {
                status.text="Nie można otworzyć portfela: "+safeError(e)
                button("Diagnostyka sprzętu"){diagnostics()}
            }
        }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("step",step.name);outState.putString("profile",profileChoice?.name)
        outState.putBoolean("experimental",experimentalAccepted);outState.putBoolean("security",securityAccepted)
        outState.putString("name",draftName);outState.putString("url",draftUrl)
        outState.putString("network",draftNetwork);outState.putString("issuer",draftIssuer)
        outState.putString("patch",draftPatch)
    }
    private fun dp(value:Int)=(value*resources.displayMetrics.density+0.5f).toInt()
    private fun rounded(color:Int,radius:Int=24,stroke:Int?=null)=GradientDrawable().apply {
        setColor(color);cornerRadius=dp(radius).toFloat()
        if(stroke!=null)setStroke(dp(1),stroke)
    }
    private fun screen(lightMode:Boolean=false) {
        light=lightMode;buttons.clear()
        root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(24),dp(16),dp(24),dp(24))
        }
        val scroll=ScrollView(this).apply {
            isFillViewport=true;setBackgroundColor(if(light)lightBg else navy);addView(root)
        }
        setContentView(scroll)
        val mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if(light)mask else 0,mask)
        scroll.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            view.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom))
            insets
        }
        scroll.requestApplyInsets()
    }
    private fun text(value:String,size:Float=18f,color:Int=foreground,target:LinearLayout=root,
                     bold:Boolean=false,center:Boolean=false):TextView=TextView(this).apply {
        text=value;textSize=size;setTextColor(color)
        typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
        setPadding(0,dp(5),0,dp(5));if(center)gravity=Gravity.CENTER
        target.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    private fun space(height:Int,target:LinearLayout=root) {
        target.addView(View(this),LinearLayout.LayoutParams(1,dp(height)))
    }
    private fun panel(target:LinearLayout=root):LinearLayout=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        background=rounded(if(light)Color.WHITE else darkCard,28,
            if(light)Color.rgb(220,227,240) else Color.rgb(64,82,130))
        setPadding(dp(16),dp(12),dp(16),dp(12))
        target.addView(this,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12);bottomMargin=dp(4)})
    }
    private fun row(target:LinearLayout=root):LinearLayout=LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
        target.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    private fun input(label:String,value:String,kind:Int=InputType.TYPE_CLASS_TEXT,changed:(String)->Unit):EditText {
        text(label,16f,muted,bold=true)
        return EditText(this).apply {
            hint=label;inputType=kind;setTextColor(foreground);setHintTextColor(muted);setSingleLine(true)
            textSize=18f;background=rounded(if(light)Color.WHITE else darkCard,20,
                if(light)Color.rgb(203,213,225) else Color.rgb(92,112,164))
            setPadding(dp(16),dp(12),dp(16),dp(12));minimumHeight=dp(56)
            setText(value)
            addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { changed(s?.toString().orEmpty()) }
                override fun afterTextChanged(s:Editable?) {}
            })
            root.addView(this,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
        }
    }
    private fun button(label:String,secondary:Boolean=false,target:LinearLayout=root,weight:Float=0f,
                       action:()->Unit):Button=Button(this).apply {
        text=label;isAllCaps=false;textSize=18f;minimumHeight=dp(56);minHeight=dp(56)
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        backgroundTintList=null;stateListAnimator=null
        background=rounded(if(secondary)if(light)Color.WHITE else darkCard else blue,22)
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),
            intArrayOf(if(light)Color.rgb(100,116,139) else pale,if(secondary&&light)ink else Color.WHITE)))
        setPadding(dp(12),dp(10),dp(12),dp(10));setOnClickListener{action()}
        target.addView(this,LinearLayout.LayoutParams(if(weight>0f)0 else -1,-2,weight).apply {
            topMargin=dp(8);bottomMargin=dp(4);if(weight>0f){leftMargin=dp(3);rightMargin=dp(3)}
        })
        buttons.add(this)
    }
    private fun heading(title:String,subtitle:String) {
        text(title,30f,bold=true);text(subtitle,18f,muted)
    }
    private fun diagnostics() { startActivity(Intent(this,MainActivity::class.java)) }
    private fun safeError(e:Throwable):String=e.message?.take(160)?.replace(Regex("[\\r\\n]")," ")?:e.javaClass.simpleName

    private suspend fun render(message:String="") {
        val c=setup.config()
        val wallet=runtime
        if(wallet==null) { renderSetup(c,message);return }
        val snapshot=withContext(Dispatchers.IO) {
            val trust=wallet.trust.current()
            val now=(System.currentTimeMillis()/1000).coerceAtLeast(0).toULong()
            Snapshot(wallet.wallet.balance(),wallet.wallet.listCoins(),wallet.wallet.pendingDeliveries(),
                trust.snapshot.version,trust.stale(now),wallet.wallet.resumableTransfers(),wallet.wallet.onlineIntents())
        }
        if(justRegistered) {
            screen()
            text("UnplugPay",32f,bold=true)
            space(40)
            text("Portfel jest gotowy",34f,bold=true,center=true)
            text("Certyfikat portfela i pakiet zaufania zostały zweryfikowane.",18f,pale,center=true)
            val card=panel()
            text("Dostępne środki testowe",18f,pale,card)
            text(PaymentEngine.formatAmount(snapshot.balance)+" OTC-TEST",36f,target=card,bold=true)
            status=text(message.ifBlank{"Możesz odbierać płatności offline."},18f)
            button("Przejdź do portfela"){justRegistered=false;launchAction("Odczyt portfela…"){""}}
            return
        }
        screen()
        text("UnplugPay",28f,bold=true)
        text((c?.pseudonym?:"Portfel")+"  ·  "+(c?.profile?.name?:""),14f,muted)
        text("Dostępne środki",15f,muted)
        text(PaymentEngine.formatAmount(snapshot.balance)+" OTC-TEST",32f,accent)
        text(if(online())"Internet dostępny — płatności nadal bezpośrednie" else "OFFLINE — płatności bez Internetu",14f,muted)
        text("Wersja zaufania: "+snapshot.version+(if(snapshot.stale)" · nieaktualna (ostrzeżenie)" else ""),14f,muted)
        text("Eksperymentalny prototyp · bez prawdziwych pieniędzy",13f,muted)
        status=text(message.ifBlank { "Gotowy do operacji" },16f)
        button("Zapłać") {
            launchAction("Wyszukiwanie odbiorcy…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false) { session ->
                    outcome(engine.pay(this@WalletActivity,session){amount,name ->
                        ask("Potwierdź płatność",PaymentEngine.formatAmount(amount)+" OTC-TEST dla "+name)
                    })
                }
            }
        }
        button("Odbierz") {
            launchAction("Odbieranie…") {
                val amount=askAmount("Kwota do odebrania")?:return@launchAction "Anulowano"
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(true){ session->outcome(engine.receive(session,amount)) }
            }
        }
        button("Ponów odbiór oczekującej płatności") {
            launchAction("Wznawianie odbioru…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(true){ session->outcome(engine.receive(session,0uL)) }
            }
        }
        if(snapshot.pending.isNotEmpty()) button("Ponów dostarczenie ("+snapshot.pending.size+")") {
            launchAction("Wznawianie dostarczenia…") {
                val pending=snapshot.pending.first()
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false){ session->outcome(engine.retry(session,pending)) }
            }
        }
        if(snapshot.signing.isNotEmpty()) {
            button("Dokończ podpisywanie ("+snapshot.signing.size+")") {
                launchAction("Kontynuowanie podpisów…") {
                    val plan=snapshot.signing.first()
                    val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                    outcome(engine.finishSigning(this@WalletActivity,plan){amount,name->
                        ask("Dokończ tę samą płatność",PaymentEngine.formatAmount(amount)+" OTC-TEST dla "+name)
                    })
                }
            }
            button("Anuluj niepodpisany intent") {
                launchAction("Anulowanie…") {
                    val plan=snapshot.signing.first()
                    if(!ask("Anuluj przygotowanie","Możliwe tylko przed rozpoczęciem podpisu."))return@launchAction "Anulowano operację"
                    if(withContext(Dispatchers.IO){wallet.wallet.cancelUnsigned(plan.txId)})"Przygotowanie anulowane"
                    else "Nie można odblokować już podpisywanych wejść"
                }
            }
        }
        val available=snapshot.coins.filter{it.state==CoinState.AVAILABLE}
        if(available.isNotEmpty()) {
            listOf(OnlineKind.REDEEM to "Wykup monetę (online)",OnlineKind.REFRESH to "Odśwież monetę (online)").forEach { (kind,label)->
                button(label) {
                    launchAction(label+"…") {
                        require(online()) { "Wymagany Internet" }
                        val selected=chooseCoin(available)?:return@launchAction "Anulowano"
                        if(!ask(label,PaymentEngine.formatAmount(selected.coin.output.amount)+" OTC-TEST; podpis zużywa stary klucz."))
                            return@launchAction "Anulowano"
                        val op=OnlineOperations(this@WalletActivity,wallet,requireNotNull(c).profile)
                        val intent=op.prepare(kind,selected.coin.coinId)
                        if(op.authorize(this@WalletActivity,intent))"Podpisany wniosek zapisany — prześlij raport"
                        else "Wniosek niepewny lub klucz utracony; saldo nie zostało przywrócone"
                    }
                }
            }
        }
        snapshot.onlineIntents.firstOrNull{it.state=="PREPARED"}?.let{intent->
            button("Wznów przygotowany wniosek online"){
                launchAction("Wznawianie wniosku…"){
                    require(online())
                    val op=OnlineOperations(this@WalletActivity,wallet,requireNotNull(c).profile)
                    if(op.authorize(this@WalletActivity,intent))"Wniosek podpisany; prześlij raport" else "Podpis niepewny"
                }
            }
            button("Anuluj niepodpisany wniosek online"){
                launchAction("Anulowanie…"){
                    if(withContext(Dispatchers.IO){wallet.wallet.cancelOnlineUnsigned(intent.id)})"Wniosek anulowany" else "Nie można odblokować monety"
                }
            }
        }
        button("Zasil portfel testowy (online)") {
            launchAction("Emisja testowa…") {
                val amount=askAmount("Kwota emisji")?:return@launchAction "Anulowano"
                MintClient(this@WalletActivity,setup,wallet).mint(amount)
                "Zweryfikowana emisja zapisana"
            }
        }
        button("Prześlij raport rozliczeniowy (online)") {
            launchAction("Wysyłanie raportu…") {
                SettlementClient(this@WalletActivity,wallet,IssuerHttpClient(requireNotNull(c).url)).upload()
                "Zweryfikowano podpisaną odpowiedź emitenta; sprawdź stan monet"
            }
        }
        button("Odśwież saldo") { launchAction("Odczyt portfela…"){ "Saldo odczytane" } }
        text("Historia monet i ich stan",20f)
        if(snapshot.coins.isEmpty())text("Brak zapisanych monet",14f,muted)
        snapshot.coins.takeLast(100).reversed().forEach { coin ->
            text(PaymentEngine.formatAmount(coin.coin.output.amount)+" OTC-TEST · "+stateLabel(coin.state),14f,muted)
        }
        if(snapshot.onlineIntents.isNotEmpty()) {
            text("Wnioski online",20f)
            snapshot.onlineIntents.forEach{ text(it.kind.name+" · "+it.state,14f,muted) }
        }
        button("Diagnostyka sprzętu"){diagnostics()}
    }
    private data class Snapshot(val balance:ULong,val coins:List<LocalCoin>,val pending:List<PendingDelivery>,
                                val version:ULong,val stale:Boolean,val signing:List<SigningPlan>,val onlineIntents:List<OnlineIntent>)
    private fun stateLabel(s:CoinState):String=when(s) {
        CoinState.AVAILABLE->"dostępna"
        CoinState.PREPARED,CoinState.SIGNING,CoinState.SIGNATURE_SAVED->"zablokowana do płatności"
        CoinState.SIGNED_PENDING->"wydana, oczekuje na dostarczenie"
        CoinState.DELIVERED,CoinState.SETTLED,CoinState.SPENT_KNOWN->"wydana"
        CoinState.UNCERTAIN->"niepewna — nie można wydać"
        CoinState.LOST->"utracona"
        CoinState.QUARANTINED->"kwarantanna"
    }
    private fun outcome(result:PaymentOutcome):String=when(result) {
        is PaymentOutcome.Delivered->"Płatność dostarczona"
        is PaymentOutcome.Received->"Płatność odebrana"
        is PaymentOutcome.Pending->"Płatność oczekująca lub niepewna. Środki pozostają zablokowane."
        PaymentOutcome.Cancelled->"Anulowano przed podpisaniem"
    }

    private fun secure()=getSystemService(KeyguardManager::class.java)?.isDeviceSecure==true
    private fun strongBox()=packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    private fun singleUse()=packageManager.hasSystemFeature(PackageManager.FEATURE_KEYSTORE_SINGLE_USE_KEY)
    private fun limitedUse()=packageManager.hasSystemFeature(PackageManager.FEATURE_KEYSTORE_LIMITED_USE_KEY)
    private fun hardwareHint()=singleUse()||limitedUse()
    private fun goStep(destination:Step) {step=destination;renderSetup(setup.config(),"")}
    private fun check(label:String,value:Boolean,target:LinearLayout=root) {
        text((if(value)"✓  " else "—  ")+label,18f,if(value)green else amber,target)
    }
    private fun checkBox(label:String,checked:Boolean,changed:(Boolean)->Unit):CheckBox=CheckBox(this).apply {
        text=label;textSize=18f;setTextColor(foreground)
        buttonTintList=ColorStateList.valueOf(blue);isChecked=checked
        minimumHeight=dp(48);setOnCheckedChangeListener { _,v->changed(v) }
        root.addView(this,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(8);bottomMargin=dp(8)})
    }
    private fun requireActivation(profile:HardwareProfile) {
        require(online()){"Połącz się z Internetem"}
        require(secure()){"Ustaw bezpieczną blokadę ekranu"}
        require(hardwareHint()){"Brak lokalnej flagi sprzętowego limitu użyć"}
        require(profile!=HardwareProfile.STRONGBOX||strongBox()){"StrongBox niedostępny"}
    }
    private fun renderSetup(c:SetupConfig?,message:String) {
        if(c!=null) {
            screen(true)
            text("UnplugPay",28f,bold=true)
            heading("Dokończ rejestrację","Zapisana konfiguracja portfela testowego")
            status=text(message.ifBlank{"Rejestracja wymaga połączenia z emitentem."},18f,muted)
            val card=panel()
            text(c.pseudonym,24f,target=card,bold=true)
            text(c.profile.name+" · profil eksperymentalny",18f,muted,card)
            check("Bezpieczna blokada ekranu",secure(),card)
            check("Internet dostępny",online(),card)
            button("Zarejestruj / wznów rejestrację") {
                launchAction("Rejestrowanie…") {
                    requireActivation(c.profile)
                    runtime=setup.register();justRegistered=true;"Portfel zarejestrowany"
                }
            }
            button("Ustaw blokadę ekranu",true){openSecuritySettings()}
            button("Sprawdź ponownie",true){renderSetup(c,"")}
            button("Diagnostyka sprzętu",true){diagnostics()}
            return
        }
        screen(step!=Step.WELCOME)
        text("UnplugPay",28f,bold=true)
        if(step!=Step.WELCOME) {
            val index=step.ordinal
            text("Krok "+index+" z 4",16f,muted,bold=true)
            val progress=row()
            repeat(4){i->
                progress.addView(View(this).apply{background=rounded(if(i<index)blue else Color.rgb(215,224,242),4)},
                    LinearLayout.LayoutParams(0,dp(5),1f).apply{rightMargin=dp(5)})
            }
        }
        status=text(message,18f,muted)
        when(step) {
            Step.WELCOME -> {
                space(28)
                val hero=panel();space(18,hero)
                text("↔",76f,Color.WHITE,hero,true,true)
                text("Płać. Nawet bez Internetu.",36f,Color.WHITE,hero,true,true)
                text("Przesyłaj środki między telefonami i odbieraj je bez połączenia z siecią.",18f,pale,hero,center=true)
                space(18,hero);space(16)
                text("Jednorazowa rejestracja wymaga Internetu. Płatności później działają offline.",18f,pale)
                button("Utwórz portfel"){goStep(Step.HARDWARE)}
                text("OTC-TEST · prototyp eksperymentalny, bez prawdziwych pieniędzy",16f,pale,center=true)
                button("Diagnostyka sprzętu",true){diagnostics()}
            }
            Step.HARDWARE -> {
                heading("Sprawdźmy Twój telefon","Wstępne sprawdzenie urządzenia")
                val card=panel()
                text(android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL,20f,target=card,bold=true)
                check("Android 12 lub nowszy",android.os.Build.VERSION.SDK_INT>=31,card)
                check("StrongBox",strongBox(),card)
                check("Flaga klucza jednorazowego",singleUse(),card)
                check("Flaga kluczy z limitem użyć",limitedUse(),card)
                text("Flagi systemowe nie są dowodem sprzętowego wymuszenia limitu. Atestacja i kwalifikacja nadal są wymagane.",18f,muted,card)
                text("Wybierz jawnie profil eksperymentalny",18f,bold=true)
                val group=RadioGroup(this).apply {orientation=RadioGroup.VERTICAL}
                HardwareProfile.entries.forEach { profile->
                    val supported=hardwareHint()&&(profile!=HardwareProfile.STRONGBOX||strongBox())
                    group.addView(RadioButton(this).apply {
                        id=View.generateViewId()
                        text=profile.name+if(!supported)" — niedostępny" else ""
                        textSize=18f;setTextColor(ink);buttonTintList=ColorStateList.valueOf(blue)
                        minimumHeight=dp(48);isEnabled=supported
                        isChecked=profileChoice==profile&&supported
                        setOnClickListener {profileChoice=profile}
                    })
                }
                root.addView(group)
                checkBox("Rozumiem, że profil jest eksperymentalny i portfel używa wyłącznie OTC-TEST.",experimentalAccepted){experimentalAccepted=it}
                if(!hardwareHint())text("Brak lokalnej flagi sprzętowego limitu użyć. Nie można aktywować portfela płatniczego na tym urządzeniu.",18f,amber)
                button("Kontynuuj") {
                    if(!hardwareHint()||profileChoice==null||!experimentalAccepted||
                        (profileChoice==HardwareProfile.STRONGBOX&&!strongBox()))
                        status.text="Wybierz dostępny profil i zaakceptuj tryb eksperymentalny."
                    else goStep(Step.PROFILE)
                }
                button("Diagnostyka sprzętu",true){diagnostics()}
                button("Wróć",true){goStep(Step.WELCOME)}
            }
            Step.PROFILE -> {
                heading("Jak mamy Cię nazywać?","Pseudonim będzie widoczny dla drugiej strony płatności.")
                text("Nie podawaj pełnych danych osobowych. Pseudonim nie potwierdza tożsamości.",18f,muted)
                val name=input("Nazwa wyświetlana",draftName){draftName=it}
                button("Kontynuuj") {
                    val value=draftName.trim()
                    if(value.isBlank()||value.toByteArray(Charsets.UTF_8).size>128)name.error="Podaj pseudonim (maksymalnie 128 bajtów)"
                    else{draftName=value;goStep(Step.SECURITY)}
                }
                button("Wróć",true){goStep(Step.HARDWARE)}
            }
            Step.SECURITY -> {
                heading("Zabezpiecz portfel","Potwierdzaj podpisy płatności biometrią lub blokadą ekranu.")
                val card=panel()
                check("Bezpieczna blokada ekranu",secure(),card)
                text("Wyłączenie blokady ekranu może trwale unieważnić klucze monet. Utraconych środków nie można automatycznie przywrócić.",18f,amber,card,true)
                button("Ustawienia zabezpieczeń",true){openSecuritySettings()}
                checkBox("Rozumiem ryzyko utraty środków po wyłączeniu blokady ekranu.",securityAccepted){securityAccepted=it}
                button("Kontynuuj") {
                    if(!secure())status.text="Ustaw PIN, wzór lub hasło blokady ekranu."
                    else if(!securityAccepted)status.text="Potwierdź zapoznanie się z ostrzeżeniem."
                    else goStep(Step.ISSUER)
                }
                button("Wróć",true){goStep(Step.PROFILE)}
            }
            Step.ISSUER -> {
                heading("Aktywuj portfel","Jednorazowa rejestracja u emitenta")
                check("Internet dostępny",online())
                text("Pseudonim: "+draftName+" · "+profileChoice?.name,18f,muted)
                text("Konfiguracja testowa emitenta",22f,bold=true)
                text("Adres, klucz publiczny i identyfikator sieci uzyskaj z niezależnie zweryfikowanego źródła. Nie pobieramy automatycznie niezaufanego klucza.",18f,muted)
                input("Adres HTTPS emitenta",draftUrl,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI){draftUrl=it}
                input("network_id (64 znaki hex)",draftNetwork){draftNetwork=it}
                input("SPKI emitenta (Base64)",draftIssuer){draftIssuer=it}
                input("Minimalne poprawki OS (RRRRMM)",draftPatch,InputType.TYPE_CLASS_NUMBER){draftPatch=it}
                button("Aktywuj portfel") {
                    launchAction("Rejestrowanie portfela…") {
                        val profile=requireNotNull(profileChoice){"Wybierz profil urządzenia"}
                        requireActivation(profile)
                        require(securityAccepted&&experimentalAccepted){"Wymagana akceptacja ostrzeżeń"}
                        val net=draftNetwork.trim();require(net.matches(Regex("[0-9a-fA-F]{64}"))){"Niepoprawny network_id"}
                        val patch=draftPatch.trim();require(patch.matches(Regex("[0-9]{6}"))&&patch.takeLast(2).toInt() in 1..12){"Podaj poprawki w formacie RRRRMM"}
                        val conf=SetupConfig(draftUrl.trim(),net.idBytes(),
                            Bytes.of(Base64.decode(draftIssuer.trim(),Base64.DEFAULT)),
                            draftName.trim(),profile,patch.toInt(),true)
                        withContext(Dispatchers.IO){setup.configure(conf)}
                        runtime=setup.register();justRegistered=true;"Portfel zarejestrowany"
                    }
                }
                button("Wróć",true){goStep(Step.SECURITY)}
            }
        }
    }
    private fun openSecuritySettings() {
        returningFromSecurity=true
        startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
    }
    override fun onResume() {
        super.onResume()
        if(returningFromSecurity&&::setup.isInitialized&&runtime==null&&work?.isActive!=true) {
            returningFromSecurity=false;renderSetup(setup.config(),"")
        }
    }
    @Deprecated("Native Activity back navigation")
    override fun onBackPressed() {
        if(work?.isActive==true) {
            radio?.close()
            status.text="Operacja w toku. Przerwanie łączności nie przywraca podpisanych środków."
            return
        }
        if(runtime==null&&setup.config()==null&&step!=Step.WELCOME) {
            goStep(Step.entries[step.ordinal-1]);return
        }
        super.onBackPressed()
    }
    private fun launchAction(label:String,action:suspend ()->String) {
        if(work?.isActive==true)return
        buttons.forEach { it.isEnabled=false };status.text=label
        work=scope.launch {
            val message=try { action() } catch(e:CancellationException){throw e}
                catch(e:Exception) { "Operacja niepotwierdzona: "+safeError(e) }
            finally { radio?.close();radio=null }
            try { render(message) } catch(e:Exception) {
                status.text="Błąd odczytu: "+safeError(e);buttons.forEach{it.isEnabled=true}
            }
        }
    }
    private suspend fun useRadio(receiver:Boolean,action:suspend(TransportSession)->String):String {
        require(permissions()) { "Brak uprawnień komunikacji w pobliżu" }
        val adapter=NearbyTransport(this);radio=adapter
        try {
            val session=if(receiver)adapter.advertise() else adapter.discover()
            val ok=ask("Porównaj kod na obu telefonach",session.authToken+"\nPotwierdź tylko, jeśli kody są takie same.")
            session.accept(ok)
            return action(session)
        } finally { adapter.close();radio=null }
    }
    private suspend fun ask(title:String,message:String):Boolean=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val dialog=AlertDialog.Builder(this@WalletActivity).setTitle(title).setMessage(message)
                .setPositiveButton("Potwierdź"){_,_->if(c.isActive)c.resume(true)}
                .setNegativeButton("Anuluj"){_,_->if(c.isActive)c.resume(false)}
                .setOnCancelListener{if(c.isActive)c.resume(false)}.create()
            dialog.show()
            c.invokeOnCancellation { runOnUiThread { dialog.dismiss() } }
        }
    }
    private suspend fun chooseCoin(coins:List<LocalCoin>):LocalCoin?=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val labels=coins.map{PaymentEngine.formatAmount(it.coin.output.amount)+" OTC-TEST · "+it.coin.coinId.hex().take(8)}
            val dialog=AlertDialog.Builder(this@WalletActivity).setTitle("Wybierz monetę")
                .setItems(labels.toTypedArray()){_,index->if(c.isActive)c.resume(coins[index])}
                .setNegativeButton("Anuluj"){_,_->if(c.isActive)c.resume(null)}
                .setOnCancelListener{if(c.isActive)c.resume(null)}.create()
            dialog.show();c.invokeOnCancellation{runOnUiThread{dialog.dismiss()}}
        }
    }
    private suspend fun askAmount(title:String):ULong?=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val value=EditText(this@WalletActivity).apply {
                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;hint="30,00"
            }
            val dialog=AlertDialog.Builder(this@WalletActivity).setTitle(title).setView(value)
                .setPositiveButton("OK",null)
                .setNegativeButton("Anuluj"){_,_->if(c.isActive)c.resume(null)}
                .setOnCancelListener{if(c.isActive)c.resume(null)}.create()
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try { val amount=parseAmount(value.text.toString());if(c.isActive)c.resume(amount);dialog.dismiss() }
                catch(_:Exception){value.error="Podaj dodatnią kwotę do dwóch miejsc po przecinku"}
            }
            c.invokeOnCancellation{runOnUiThread{dialog.dismiss()}}
        }
    }
    private suspend fun permissions():Boolean {
        val missing=NearbyTransport.permissions().filter{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
        if(missing.isEmpty())return true
        return suspendCancellableCoroutine { c ->
            permissionRequest=c;requestPermissions(missing.toTypedArray(),91)
            c.invokeOnCancellation { if(permissionRequest===c)permissionRequest=null }
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,results)
        if(requestCode==91) {
            val c=permissionRequest;permissionRequest=null
            if(c?.isActive==true)c.resume(NearbyTransport.permissions().all { checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED })
        }
    }
    private fun online():Boolean {
        val manager=getSystemService(ConnectivityManager::class.java)?:return false
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
    }
    override fun onStop() {
        // Foreground-only discovery; a system credential screen may interrupt a session.
        radio?.close();super.onStop()
    }
    override fun onDestroy() {
        radio?.close();val running=work;scope.cancel()
        val wallet=runtime
        if(running?.isActive==true)running.invokeOnCompletion{wallet?.close()} else wallet?.close()
        super.onDestroy()
    }
    companion object {
        internal fun parseAmount(raw:String):ULong {
            val s=raw.trim().replace(',','.')
            require(s.matches(Regex("[0-9]{1,16}(\\.[0-9]{1,2})?")))
            val parts=s.split('.')
            val whole=parts[0].toULong()
            val fraction=parts.getOrNull(1)?.padEnd(2,'0')?.toULong()?:0uL
            require(whole<=(ULong.MAX_VALUE-fraction)/100uL)
            val amount=whole*100uL+fraction;require(amount>0uL)
            return amount
        }
    }
}
