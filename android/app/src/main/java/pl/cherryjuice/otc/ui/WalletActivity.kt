package pl.cherryjuice.otc.ui

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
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
import pl.cherryjuice.otc.protocol.*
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
    private enum class Step { WELCOME, HARDWARE, PROFILE, SECURITY, ISSUER }
    private enum class Page { HOME, PAYMENTS, HISTORY, FUNDS, SETTLEMENT, SETTINGS }
    private var page=Page.HOME
    private lateinit var shell:LinearLayout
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
            page=Page.entries.firstOrNull{it.name==state.getString("page")}?:Page.HOME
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
            } catch(e:CancellationException){throw e} catch(e:Exception) {
                status.text="Nie można otworzyć portfela: "+safeError(e)
                button("Diagnostyka sprzętu"){diagnostics()}
            }
        }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("step",step.name);outState.putString("profile",profileChoice?.name);outState.putString("page",page.name)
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
        shell=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=if(light)rounded(lightBg,0) else GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(17,27,64),navy,Color.rgb(38,59,133)))
        }
        val scroll=ScrollView(this).apply {isFillViewport=true;addView(root)}
        shell.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(shell)
        val mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if(light)mask else 0,mask)
        shell.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            view.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom))
            insets
        }
        shell.requestApplyInsets()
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
        val whiteAction=secondary&&(light||weight>0f&&label=="Odbierz")
        val enabledBg=if(whiteAction)Color.WHITE else if(secondary)darkCard else blue
        val enabledFg=if(whiteAction)ink else Color.WHITE
        background=StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled),rounded(if(light)Color.rgb(226,232,240) else Color.rgb(44,57,91),22))
            addState(intArrayOf(android.R.attr.state_pressed),rounded(Color.rgb(38,59,160),22))
            addState(intArrayOf(),rounded(enabledBg,22,if(secondary&&!whiteAction)Color.rgb(96,116,170) else null))
        }
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf(android.R.attr.state_pressed),intArrayOf()),
            intArrayOf(if(light)Color.rgb(71,85,105) else pale,Color.WHITE,enabledFg)))
        setPadding(dp(12),dp(10),dp(12),dp(10));setOnClickListener{action()}
        target.addView(this,LinearLayout.LayoutParams(if(weight>0f)0 else -1,-2,weight).apply {
            topMargin=dp(8);bottomMargin=dp(4);if(weight>0f){leftMargin=dp(3);rightMargin=dp(3)}
        })
        buttons.add(this)
    }
    private fun heading(title:String,subtitle:String) {
        text(title,30f,bold=true);text(subtitle,18f,muted)
    }
    private fun navigate(destination:Page) {
        if(work?.isActive==true)return
        page=destination
        launchAction("Odczyt portfela…"){""}
    }
    private fun navigation() {
        val nav=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER
            setPadding(dp(4),0,dp(4),dp(4))
            background=rounded(darkCard,32,Color.rgb(64,82,130))
        }
        shell.addView(nav,LinearLayout.LayoutParams(-1,-2).apply {
            leftMargin=dp(16);rightMargin=dp(16);bottomMargin=dp(8)
        })
        listOf(Page.HOME to "Portfel",Page.HISTORY to "Historia",Page.PAYMENTS to "Płatności").forEach { (dest,label) ->
            button(label,page!=dest,nav,1f){navigate(dest)}.apply {
                textSize=16f;contentDescription=label+if(page==dest)", wybrano" else ""
            }
        }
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
            val pending=wallet.wallet.pendingDeliveries()
            val pendingAmount=runCatching {
                ProtocolSchema.checkedSum(pending.map {
                    val tx=ProtocolSchema.decode(ProtocolSchema.Type.TRANSACTION,it.transaction.copy())
                    tx[0].dict()[7].array().first().dict()[0].uintValue()
                })
            }.getOrNull()
            Snapshot(wallet.wallet.balance(),wallet.wallet.listCoins(),pending,
                trust.snapshot.version,trust.stale(now),wallet.wallet.resumableTransfers(),wallet.wallet.onlineIntents(),
                if(now>=trust.issuedAtSeconds)now-trust.issuedAtSeconds else null,
                wallet.identity.walletId in trust.snapshot.revokedWallets,
                wallet.identity.walletId.hex().take(12),pendingAmount,
                if(page==Page.SETTLEMENT)wallet.wallet.settlementProofs().size else null)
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
        text("UnplugPay",26f,bold=true)
        text("Portfel testowy · "+(c?.pseudonym?:"Portfel"),16f,pale)
        status=text(message.ifBlank { "Gotowy do operacji" },18f,
            if(message.startsWith("Operacja niepotwierdzona"))Color.rgb(255,195,166) else pale)
        if(snapshot.blocked) {
            val card=panel()
            text("Portfel odwołany",22f,Color.rgb(255,195,166),card,true)
            text("Nowe płatności są zablokowane. Możesz przesłać dowody emitentowi.",18f,pale,card)
        }
        fun paymentButtons() {
            val actionRow=row()
        button("Zapłać",target=actionRow,weight=1f) {
            page=Page.PAYMENTS
            launchAction("Wyszukiwanie odbiorcy…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false) { session ->
                    outcome(engine.payWithDetails(this@WalletActivity,session){amount,name,change ->
                        ask("Potwierdź płatność","Odbiorca: "+name+"\nKwota: "+format(amount)+" OTC-TEST\nReszta z wybranych monet: "+format(change)+" OTC-TEST\n\nPłatność jest nieodwracalna. Następnie potwierdzisz podpis systemowym PIN-em lub biometrią.","Potwierdź i zapłać")
                    })
                }
            }
        }.isEnabled=!snapshot.blocked && snapshot.balance>0uL
        button("Odbierz",true,actionRow,1f) {
            page=Page.PAYMENTS
            launchAction("Odbieranie…") {
                val amount=askAmount("Kwota do odebrania")?:return@launchAction "Anulowano"
                status.text="Oczekiwanie na płatnika · "+format(amount)+" OTC-TEST"
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(true){ session->outcome(engine.receive(session,amount)) }
            }
        }.isEnabled=!snapshot.blocked
        }
        when(page) {
            Page.HOME -> {
                heading("Witaj, "+(c?.pseudonym?:""),if(online())"Internet dostępny" else "OFFLINE · płatności bez Internetu")
                val card=panel()
                text("Dostępne środki",18f,pale,card)
                text(format(snapshot.balance),46f,target=card,bold=true)
                text("OTC-TEST · bez rzeczywistych pieniędzy",16f,pale,card)
                paymentButtons()
                val trust=panel()
                text("Pakiet zaufania v"+snapshot.version,20f,
                    if(snapshot.stale)Color.rgb(255,202,127) else Color.rgb(169,240,211),trust,true)
                text("Wiek pakietu: "+trustAge(snapshot.age),18f,pale,trust)
                if(snapshot.stale)text("Pakiet nieaktualny — ostrzeżenie, nie blokada płatności.",18f,pale,trust)
                val transfers=panel()
                text("Stan operacji",22f,target=transfers,bold=true)
                text("Niedostarczone płatności: "+snapshot.pending.size,18f,pale,transfers)
                snapshot.pendingAmount?.let { text("Kwota niedostarczonych: "+format(it)+" OTC-TEST",16f,pale,transfers) }
                val uncertain=snapshot.coins.filter{it.state==CoinState.UNCERTAIN}
                val uncertainAmount=runCatching{ProtocolSchema.checkedSum(uncertain.map{it.coin.output.amount})}.getOrNull()
                text("Niepewne wejścia: "+uncertain.size+
                    (uncertainAmount?.let{" · "+format(it)+" OTC-TEST" }?:""),18f,pale,transfers)
                text("Wnioski online: "+snapshot.onlineIntents.size,18f,pale,transfers)
                if(snapshot.pending.isNotEmpty()||snapshot.signing.isNotEmpty())
                    button("Sprawdź status transferu",true,transfers){navigate(Page.PAYMENTS)}
                button("Zarządzaj środkami",true){navigate(Page.FUNDS)}
                button("Rozlicz",true){navigate(Page.SETTLEMENT)}
                button("Bezpieczeństwo",true){navigate(Page.SETTINGS)}
                button("Odśwież saldo",true){navigate(Page.HOME)}
            }
            Page.PAYMENTS -> {
                heading("Płatności","Bezpośrednie połączenie między telefonami")
                paymentButtons()
                text("Status transferów",24f,bold=true)
                if(snapshot.pending.isEmpty()&&snapshot.signing.isEmpty())text("Brak transferów wymagających wznowienia.",18f,pale)
        button("Ponów odbiór oczekującej płatności") {
            launchAction("Wznawianie odbioru…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(true){ session->outcome(engine.receive(session,0uL)) }
            }
        }
        snapshot.pending.forEach { pending ->
            val card=panel()
            text("Oczekuje na dostarczenie",22f,Color.rgb(255,202,127),card,true)
            text("Transfer "+pending.txId.hex().take(12),16f,pale,card)
            text("Podpis zapisany. Nie twórz nowej płatności.",18f,pale,card)
            button("Wznów dostarczenie",target=card) {
            launchAction("Wznawianie dostarczenia…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false){ session->outcome(engine.retry(session,pending)) }
            }
        }
            }
        snapshot.signing.forEach { plan ->
            val card=panel()
            text("Niedokończone podpisy",22f,Color.rgb(255,202,127),card,true)
            text(format(plan.amount)+" OTC-TEST · "+plan.peerName,18f,pale,card)
            button("Dokończ tę płatność",target=card) {
                launchAction("Kontynuowanie podpisów…") {
                    val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                    outcome(engine.finishSigning(this@WalletActivity,plan){amount,name->
                        ask("Dokończ tę samą płatność",PaymentEngine.formatAmount(amount)+" OTC-TEST dla "+name)
                    })
                }
            }
            button("Anuluj niepodpisany intent",true,card) {
                launchAction("Anulowanie…") {
                    if(!ask("Anuluj przygotowanie","Możliwe tylko przed rozpoczęciem podpisu."))return@launchAction "Anulowano operację"
                    if(withContext(Dispatchers.IO){wallet.wallet.cancelUnsigned(plan.txId)})"Przygotowanie anulowane"
                    else "Nie można odblokować już podpisywanych wejść"
                }
            }
        }
            }
            Page.HISTORY -> {
                heading("Historia","Monety zapisane w tym portfelu")
                text("Historia stanów monet, nie wyciąg bankowy.",16f,pale)
                if(snapshot.coins.isEmpty())text("Brak zapisanych monet",18f,pale)
                snapshot.coins.takeLast(100).reversed().forEach { coin ->
                    val card=panel()
                    text(format(coin.coin.output.amount)+" OTC-TEST",22f,target=card,bold=true)
                    text(stateLabel(coin.state),18f,if(coin.state==CoinState.AVAILABLE)Color.rgb(169,240,211)
                        else if(coin.state in listOf(CoinState.QUARANTINED,CoinState.LOST))Color.rgb(255,195,166)
                        else pale,card)
                    text("Moneta "+coin.coin.coinId.hex().take(12),14f,pale,card)
                }
                if(snapshot.coins.size>100)text("Pokazano 100 ostatnich zapisów.",16f,pale)
                button("Odśwież historię",true){navigate(Page.HISTORY)}
            }
            Page.FUNDS -> {
                heading("Zarządzaj środkami","Emisja, wykup i odświeżanie wymagają Internetu")
                text(format(snapshot.balance)+" OTC-TEST",36f,bold=true)
                if(!online())text("Brak Internetu. Możesz nadal wykonywać płatności offline.",18f,pale)
        button("Zasil portfel testowy (online)") {
            launchAction("Emisja testowa…") {
                require(online()){"Wymagany Internet"}
                val amount=askAmount("Kwota emisji")?:return@launchAction "Anulowano"
                MintClient(this@WalletActivity,setup,wallet).mint(amount)
                "Zweryfikowana emisja zapisana"
            }
        }.isEnabled=!snapshot.blocked
        val available=snapshot.coins.filter{it.state==CoinState.AVAILABLE}
        if(available.isNotEmpty()) {
            listOf(OnlineKind.REDEEM to "Wykup monetę (online)",OnlineKind.REFRESH to "Odśwież monetę (online)").forEach { (kind,label)->
                button(label,true) {
                    launchAction(label+"…") {
                        require(online()) { "Wymagany Internet" }
                        val selected=chooseCoin(available)?:return@launchAction "Anulowano"
                        if(!ask(label,PaymentEngine.formatAmount(selected.coin.output.amount)+" OTC-TEST; podpis zużywa stary klucz."))
                            return@launchAction "Anulowano"
                        val op=OnlineOperations(this@WalletActivity,wallet,requireNotNull(c).profile)
                        val intent=op.prepare(kind,selected.coin.coinId)
                        page=Page.SETTLEMENT
                        if(op.authorize(this@WalletActivity,intent))"Podpisany wniosek zapisany — prześlij raport"
                        else "Wniosek niepewny lub klucz utracony; saldo nie zostało przywrócone"
                    }
                }.isEnabled=!snapshot.blocked
            }
        }
                text("Odświeżanie skraca historię monety, nie zwiększa jej wartości.",18f,pale)
                button("Rozliczenie wniosków",true){navigate(Page.SETTLEMENT)}
                button("Wróć do portfela",true){navigate(Page.HOME)}
            }
            Page.SETTLEMENT -> {
                heading("Rozliczenie","Prześlij dowody i wnioski do emitenta")
                val card=panel()
                text("Zapisane grafy dowodowe: "+(snapshot.proofCount?:0),18f,target=card)
                text("Wnioski online: "+snapshot.onlineIntents.size,18f,pale,card)
                text("Liczba grafów nie jest liczbą nierozliczonych transakcji.",16f,pale,card)
                snapshot.onlineIntents.forEach{ text(it.kind.name+" · "+it.state,16f,pale,card) }
                if(!online())text("Połącz się z Internetem, aby rozliczyć operacje.",18f,pale)
        snapshot.onlineIntents.filter{it.state=="PREPARED"}.forEach{intent->
            text(intent.kind.name+" · przygotowany",18f,pale)
            button("Wznów przygotowany wniosek online"){
                launchAction("Wznawianie wniosku…"){
                    require(online()){"Wymagany Internet"}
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
        button("Prześlij raport rozliczeniowy (online)") {
            launchAction("Wysyłanie raportu…") {
                require(online()){"Wymagany Internet"}
                SettlementClient(this@WalletActivity,wallet,IssuerHttpClient(requireNotNull(c).url)).upload()
                "Zweryfikowano podpisaną odpowiedź emitenta; sprawdź stan monet"
            }
        }
                button("Wróć do portfela",true){navigate(Page.HOME)}
            }
            Page.SETTINGS -> {
                heading("Bezpieczeństwo","Stan portfela i urządzenia")
                val card=panel()
                text("Portfel "+snapshot.walletId,18f,target=card,bold=true)
                text(if(snapshot.blocked)"Certyfikat: odwołany" else "Certyfikat: zarejestrowany, brak znanego odwołania",18f,pale,card)
                text("Profil "+c?.profile?.name+" · eksperymentalny",18f,pale,card)
                text("Pakiet zaufania v"+snapshot.version+" · "+trustAge(snapshot.age),18f,pale,card)
                text(if(secure())"Blokada ekranu aktywna" else "Brak bezpiecznej blokady ekranu",18f,pale,card)
                text("Wyłączenie blokady ekranu może trwale unieważnić klucze monet.",18f,Color.rgb(255,202,127),card)
                button("Diagnostyka sprzętu",true){diagnostics()}
                button("Wróć do portfela",true){navigate(Page.HOME)}
            }
        }
        navigation()
    }
    private fun format(value:ULong)=PaymentEngine.formatAmount(value).replace('.',',')
    private fun trustAge(seconds:ULong?):String=when {
        seconds==null->"nieznany (sprawdź zegar urządzenia)"
        seconds>=86400uL->(seconds/86400uL).toString()+" dni"
        seconds>=3600uL->(seconds/3600uL).toString()+" godz."
        else->(seconds/60uL).toString()+" min"
    }
    private data class Snapshot(val balance:ULong,val coins:List<LocalCoin>,val pending:List<PendingDelivery>,
                                val version:ULong,val stale:Boolean,val signing:List<SigningPlan>,val onlineIntents:List<OnlineIntent>,
                                val age:ULong?,val blocked:Boolean,val walletId:String,val pendingAmount:ULong?,val proofCount:Int?)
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
        if(runtime!=null&&(page!=Page.HOME||justRegistered)) {
            justRegistered=false;navigate(Page.HOME);return
        }
        if(runtime==null&&setup.config()==null&&step!=Step.WELCOME) {
            goStep(Step.entries[step.ordinal-1]);return
        }
        super.onBackPressed()
    }
    private fun launchAction(label:String,action:suspend ()->String) {
        if(work?.isActive==true)return
        val previousButtons=buttons.associateWith{it.isEnabled}
        buttons.forEach { it.isEnabled=false };status.text=label
        work=scope.launch {
            val message=try { action() } catch(e:CancellationException){throw e}
                catch(e:Exception) { "Operacja niepotwierdzona: "+safeError(e) }
            finally { radio?.close();radio=null }
            try { render(message) } catch(e:CancellationException){throw e} catch(e:Exception) {
                status.text="Błąd odczytu: "+safeError(e)
                previousButtons.forEach { (button,enabled)->if(button in buttons)button.isEnabled=enabled }
            }
        }
    }
    private suspend fun useRadio(receiver:Boolean,action:suspend(TransportSession)->String):String {
        require(permissions()) { "Brak uprawnień komunikacji w pobliżu" }
        val adapter=NearbyTransport(this);radio=adapter
        try {
            val session=if(receiver)adapter.advertise() else adapter.discover()
            val ok=ask("Porównaj kod na obu telefonach",session.authToken+"\n\nPotwierdź wyłącznie, jeśli kod jest identyczny na obu ekranach.","Kody identyczne","Kody różne")
            session.accept(ok)
            if(!ok)return "Odrzucono połączenie przed podpisem"
            status.text="Uwierzytelnianie i weryfikacja płatności…"
            return action(session)
        } finally { adapter.close();radio=null }
    }
    private suspend fun ask(title:String,message:String,positive:String="Potwierdź",negative:String="Anuluj"):Boolean=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val dialog=AlertDialog.Builder(this@WalletActivity).setTitle(title).setMessage(message)
                .setPositiveButton(positive){_,_->if(c.isActive)c.resume(true)}
                .setNegativeButton(negative){_,_->if(c.isActive)c.resume(false)}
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
