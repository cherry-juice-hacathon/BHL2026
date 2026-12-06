package pl.cherryjuice.otc.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.net.Network
import android.view.Window
import java.text.DateFormat
import java.util.Date
import pl.cherryjuice.otc.proof.*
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
import android.view.View
import android.widget.*
import kotlinx.coroutines.*
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.issuer.*
import pl.cherryjuice.otc.payment.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.transport.*
import pl.cherryjuice.otc.wallet.*
import kotlin.coroutines.resume

/**
 * Functional Polish wallet UI.
 * No fake balance, mint, ACK or settlement success states.
 */
class WalletActivity:Activity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var setup:LocalSetup
    private var runtime:WalletRuntime?=null
    private var work:Job?=null
    private var radio:NearbyTransport?=null
    private var discoveryCancel:(()->Unit)?=null
    private var paymentResult:PaymentScreenResult?=null
    private var permissionRequest:CancellableContinuation<Boolean>?=null
    private lateinit var root:LinearLayout
    private lateinit var status:TextView
    private val buttons=mutableListOf<Button>()
    // Visual tokens from ui-design/00-design-system and 01-portfel.
    private val forest=Color.rgb(6,53,43)
    private val primary=Color.rgb(8,124,52)
    private val ink=Color.rgb(17,23,26)
    private val lightBg=Color.rgb(237,243,239)
    private val pale=Color.rgb(217,243,224)
    private val green=Color.rgb(8,117,45)
    private val amber=Color.rgb(133,74,0)
    private val darkCard=Color.rgb(23,99,65)
    private val surface=Color.rgb(253,254,253)
    private val mint=Color.rgb(232,244,236)
    private val mutedInk=Color.rgb(67,85,77)
    private fun brandGradient()=GradientDrawable(GradientDrawable.Orientation.BL_TR,
        intArrayOf(Color.rgb(4,40,34),Color.rgb(6,58,45),Color.rgb(11,130,70))).apply {
        // Match Penpot’s 0 / .62 / 1 stop positions on API 31+.
        setColors(intArrayOf(Color.rgb(4,40,34),Color.rgb(6,58,45),Color.rgb(11,130,70)),floatArrayOf(0f,.62f,1f))
    }
    private var light=false
    private val sheetTargets=java.util.WeakHashMap<LinearLayout,Boolean>()
    private fun isLightTarget(target:LinearLayout):Boolean {
        var current:android.view.View?=target
        while(current!=null) {
            if(current is LinearLayout && sheetTargets.containsKey(current))return true
            current=current.parent as? android.view.View
        }
        return light
    }
    private val uiTextColor get()=if(light)ink else Color.WHITE
    private val muted get()=if(light)Color.rgb(67,85,77) else pale
    private enum class Step { WELCOME, HARDWARE, PROFILE, SECURITY, ISSUER }
    private enum class Page { HOME, PAYMENTS, HISTORY, FUNDS, SETTLEMENT, SETTINGS }
    private var page=Page.HOME
    private var connectionToken:String?=null
    private var observedOnline:Boolean?=null
    private var foregroundActive=false
    private var lastNetworkOnline=false
    private var pendingIssuerSync=false
    private var activationWaitingForNetwork=false
    private var networkCallback:ConnectivityManager.NetworkCallback?=null
    private lateinit var shell:LinearLayout
    private var step=Step.WELCOME
    private var hardwareCheck:Job?=null
    private var securityAccepted=false
    private var justRegistered=false
    private var returningFromSecurity=false
    private var returningFromPayu=false
    private var draftName=""

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setup=LocalSetup(this)
        savedInstanceState?.let { state ->
            step=Step.entries.firstOrNull{it.name==state.getString("step")}?:Step.WELCOME
            page=Page.entries.firstOrNull{it.name==state.getString("page")}?:Page.HOME
            securityAccepted=state.getBoolean("security")
            activationWaitingForNetwork=state.getBoolean("activationWaitingForNetwork")
            draftName=state.getString("name","")
        }
        window.setDecorFitsSystemWindows(false)
        screen()
        brandWordmark()
        text("Twój portfel",14f,muted)
        status=text("Otwieranie portfela…",16f)
        work=scope.launch {
            try {
                runtime=withContext(Dispatchers.IO){setup.open()}
                render()
            } catch(e:CancellationException){throw e} catch(e:Exception) {
                status.text="Nie można otworzyć portfela: "+safeError(e)
                button("Spróbuj ponownie"){recreate()}
            }
        }
        afterWork()
    }

    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("step",step.name);outState.putString("page",page.name)
        outState.putBoolean("security",securityAccepted)
        outState.putBoolean("activationWaitingForNetwork",activationWaitingForNetwork)
        outState.putString("name",draftName)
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
            background=if(light)rounded(lightBg,0) else brandGradient()
        }
        val scroll=ScrollView(this).apply {isFillViewport=true;isVerticalScrollBarEnabled=false;addView(root)}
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
    private fun text(value:String,size:Float=18f,color:Int=uiTextColor,target:LinearLayout=root,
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
        val lightCard=isLightTarget(target)
        background=rounded(if(lightCard)mint else darkCard,26,
            if(lightCard)Color.rgb(190,219,201) else Color.rgb(71,132,99))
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
            hint=label;inputType=kind;setTextColor(uiTextColor);setHintTextColor(muted);setSingleLine(true)
            textSize=18f;background=rounded(if(light)Color.WHITE else darkCard,20,
                if(light)Color.rgb(197,218,204) else Color.rgb(93,151,115))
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
        gravity=Gravity.CENTER;includeFontPadding=false;minWidth=0;minimumWidth=0
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        backgroundTintList=null;stateListAnimator=null
        val onLight=isLightTarget(target)
        val whiteAction=secondary&&(onLight||weight>0f&&label=="Odbierz")
        val enabledBg=if(whiteAction) {if(onLight)mint else surface} else if(secondary)darkCard else primary
        val enabledFg=if(whiteAction)ink else Color.WHITE
        background=StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled),rounded(if(onLight)Color.rgb(223,233,225) else Color.rgb(40,91,67),28))
            addState(intArrayOf(android.R.attr.state_pressed),rounded(Color.rgb(6,90,38),28))
            addState(intArrayOf(),rounded(enabledBg,28,if(secondary&&!whiteAction)Color.rgb(103,158,121) else null))
        }
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf(android.R.attr.state_pressed),intArrayOf()),
            intArrayOf(if(onLight)Color.rgb(67,85,77) else pale,Color.WHITE,enabledFg)))
        setPadding(dp(12),dp(10),dp(12),dp(10));setOnClickListener{action()}
        actionIcon(label)?.let { res ->
            val drawable=getDrawable(res)?.mutate()
            drawable?.setBounds(0,0,dp(24),dp(24))
            drawable?.setTintList(textColors)
            if(weight>0f && label in setOf("Zapłać","Odbierz")) {
                setCompoundDrawables(null,drawable,null,null);minimumHeight=dp(90);minHeight=dp(90)
            } else {
                setCompoundDrawablesRelative(drawable,null,null,null)
                centerIconLabel(this)
            }
            compoundDrawablePadding=dp(6)
        }
        target.addView(this,LinearLayout.LayoutParams(if(weight>0f)0 else -1,-2,weight).apply {
            topMargin=dp(8);bottomMargin=dp(4);if(weight>0f){leftMargin=dp(3);rightMargin=dp(3)}
        })
        buttons.add(this)
    }
    // Center the entire icon + label group; preserve equal insets on narrow screens.
    private fun centerIconLabel(button:Button) {
        button.addOnLayoutChangeListener { _,left,_,right,_,_,_,_,_ ->
            if((button.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)!=Gravity.CENTER_HORIZONTAL)return@addOnLayoutChangeListener
            val glyph=button.compoundDrawablesRelative[0]?:button.compoundDrawablesRelative[2]?:return@addOnLayoutChangeListener
            val labelWidth=button.text.toString().split('\n').maxOfOrNull{button.paint.measureText(it)}?:0f
            val group=labelWidth+glyph.bounds.width()+button.compoundDrawablePadding
            val inset=maxOf(dp(12),((right-left-group)/2f).toInt())
            if(button.paddingLeft!=inset||button.paddingRight!=inset)button.setPadding(inset,button.paddingTop,inset,button.paddingBottom)
        }
    }
    private fun actionIcon(label:String):Int?=when(label) {
        "Zapłać" -> pl.cherryjuice.otc.debug.R.drawable.ic_send
        "Odbierz" -> pl.cherryjuice.otc.debug.R.drawable.ic_receive
        "Zarządzaj środkami" -> pl.cherryjuice.otc.debug.R.drawable.ic_transfer
        "Bezpieczeństwo" -> pl.cherryjuice.otc.debug.R.drawable.ic_shield
        "Rozlicz", "Odśwież saldo", "Odśwież historię" -> pl.cherryjuice.otc.debug.R.drawable.ic_refresh
        else -> null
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
        val integrated=page in setOf(Page.HOME,Page.HISTORY,Page.PAYMENTS)
        val parent=if(integrated)LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=GradientDrawable().apply {setColor(surface);cornerRadii=floatArrayOf(0f,0f,0f,0f,dp(36).toFloat(),dp(36).toFloat(),dp(36).toFloat(),dp(36).toFloat())}
            setPadding(dp(12),dp(4),dp(12),dp(12))
            shell.addView(this,LinearLayout.LayoutParams(-1,-2).apply{leftMargin=dp(8);rightMargin=dp(8);bottomMargin=dp(8)})
        } else shell
        val nav=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER
            setPadding(dp(5),dp(5),dp(5),dp(5))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(surface,lightBg)).apply {
                cornerRadius=dp(38).toFloat();setStroke(dp(1),Color.rgb(218,232,222))
            }
            elevation=0f;translationZ=0f;stateListAnimator=null
        }
        parent.addView(nav,LinearLayout.LayoutParams(-1,-2).apply {
            if(!integrated){leftMargin=dp(16);rightMargin=dp(16);bottomMargin=dp(8)}
        })
        listOf(Triple(Page.HOME,"Portfel",pl.cherryjuice.otc.debug.R.drawable.ic_home),
            Triple(Page.HISTORY,"Historia",pl.cherryjuice.otc.debug.R.drawable.ic_history),
            Triple(Page.PAYMENTS,"Płatności",pl.cherryjuice.otc.debug.R.drawable.ic_transfer)).forEach { (dest,label,icon) ->
            val selected=page==dest
            val tab=Button(this).apply {
                text=label;isAllCaps=false;textSize=12f;gravity=Gravity.CENTER;includeFontPadding=false
                typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
                minimumHeight=dp(64);minHeight=dp(64);minimumWidth=0;minWidth=0
                setPadding(dp(2),dp(5),dp(2),dp(5))
                backgroundTintList=null;stateListAnimator=null
                background=rounded(if(selected)primary else Color.TRANSPARENT,33)
                val fg=if(selected)surface else ink
                setTextColor(fg)
                val glyph=getDrawable(icon)?.mutate()
                glyph?.setBounds(0,0,dp(if(integrated)18 else 24),dp(if(integrated)18 else 24));glyph?.setTint(fg)
                setCompoundDrawables(null,glyph,null,null);compoundDrawablePadding=dp(2)
                isSelected=selected;contentDescription=label+if(selected)", wybrano" else ""
                setOnClickListener{navigate(dest)}
            }
            nav.addView(tab,LinearLayout.LayoutParams(0,-2,1f))
            buttons.add(tab)
        }
    }
    // A compact, accessible header modeled on ui-design/screens/01-portfel.png.
    /** Original SVG geometry exported as native VectorDrawable; light ink variant for dark surfaces. */
    private fun brandImage(wordmark:Boolean,onDark:Boolean):ImageView=ImageView(this).apply {
        setImageResource(if(wordmark) {
            if(onDark)pl.cherryjuice.otc.debug.R.drawable.brand_wordmark_on_dark else pl.cherryjuice.otc.debug.R.drawable.brand_wordmark
        } else {
            if(onDark)pl.cherryjuice.otc.debug.R.drawable.brand_mark_on_dark else pl.cherryjuice.otc.debug.R.drawable.brand_mark
        })
        scaleType=ImageView.ScaleType.FIT_CENTER
        contentDescription="UnplugPay"
    }
    private fun brandWordmark(target:LinearLayout=root,onDark:Boolean=!light,width:Int=188) {
        target.addView(brandImage(true,onDark),LinearLayout.LayoutParams(dp(width),dp((width*292.5/1573).toInt())).apply{topMargin=dp(4);bottomMargin=dp(12)})
    }
    private fun homeText(value:String,size:Float,color:Int,bold:Boolean=false)=TextView(this).apply {
        text=value;textSize=size;setTextColor(color);includeFontPadding=false
        typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
        if(bold)letterSpacing=-.025f
    }
    private fun headerIcon(target:LinearLayout,res:Int,label:String,action:()->Unit) {
        val b=ImageButton(this).apply {
            setImageResource(res);setColorFilter(surface);contentDescription=label
            background=rounded(Color.argb(48,255,255,255),24);backgroundTintList=null;stateListAnimator=null
            setPadding(dp(10),dp(10),dp(10),dp(10));scaleType=ImageView.ScaleType.FIT_CENTER
            setOnClickListener{if(work?.isActive!=true)action()}
        }
        target.addView(b,LinearLayout.LayoutParams(dp(44),dp(44)).apply{leftMargin=dp(4)})
    }
    private fun homeHeader(target:LinearLayout,snapshot:Snapshot) {
        val line=row(target)
        val avatar=brandImage(false,true).apply{
            background=rounded(Color.argb(26,255,255,255),16)
            contentDescription="UnplugPay · profil portfela"
        }
        line.addView(avatar,LinearLayout.LayoutParams(dp(44),dp(44)))
        val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        line.addView(info,LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(6);rightMargin=dp(4)})
        info.addView(homeText("Portfel osobisty",14f,surface,true))
        info.addView(homeText("Profil indywidualny",11f,pale))
        headerIcon(line,pl.cherryjuice.otc.debug.R.drawable.ic_search,"Szukaj w historii"){navigate(Page.HISTORY)}
        headerIcon(line,pl.cherryjuice.otc.debug.R.drawable.ic_settings,"Ustawienia i bezpieczeństwo"){navigate(Page.SETTINGS)}
        headerIcon(line,pl.cherryjuice.otc.debug.R.drawable.ic_bell,"Stan operacji i powiadomienia"){
            val details=buildString {
                append("Pakiet zaufania v"+snapshot.version+" · "+trustAge(snapshot.age))
                if(snapshot.stale)append("\nPakiet nieaktualny — ostrzeżenie, nie blokada płatności.")
                append("\nNiedostarczone płatności: "+snapshot.pending.size)
                snapshot.pendingAmount?.let{append(" · "+format(it)+" PLN")}
                val uncertain=snapshot.coins.filter{it.state==CoinState.UNCERTAIN}
                append("\nNiepewne wejścia: "+uncertain.size)
                runCatching{ProtocolSchema.checkedSum(uncertain.map{it.coin.output.amount})}.getOrNull()?.let{append(" · "+format(it)+" PLN")}
                append("\nWnioski online: "+snapshot.onlineIntents.size)
            }
            AlertDialog.Builder(this).setTitle("Stan operacji").setMessage(details)
                .setPositiveButton("Transfery"){_,_->navigate(Page.PAYMENTS)}
                .setNeutralButton("Rozlicz"){_,_->navigate(Page.SETTLEMENT)}
                .setNegativeButton("Zamknij",null).show()
        }
    }
    /** Gradient header and continuous light content sheet shared by the remaining tabs. */
    private fun lightPage(title:String,subtitle:String,message:String="",withNav:Boolean=false,back:()->Unit={navigate(Page.HOME)}) {
        val outer=root
        outer.setPadding(dp(8),dp(12),dp(8),if(withNav)0 else dp(8))
        val head=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),dp(18))
        }
        outer.addView(head,LinearLayout.LayoutParams(-1,-2))
        val backButton=Button(this).apply{
            text="";isAllCaps=false;gravity=Gravity.CENTER;includeFontPadding=false
            val arrow=getDrawable(pl.cherryjuice.otc.debug.R.drawable.ic_back)?.mutate()
            arrow?.setBounds(0,0,dp(24),dp(24));arrow?.setTint(surface)
            setCompoundDrawables(null,arrow,null,null)
            setTextColor(surface);background=rounded(Color.argb(48,255,255,255),24)
            backgroundTintList=null;stateListAnimator=null;setPadding(0,0,0,0)
            minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0
            contentDescription="Wróć";setOnClickListener{back()}
        }
        val headerRow=row(head)
        headerRow.addView(backButton,LinearLayout.LayoutParams(dp(48),dp(48)));buttons.add(backButton)
        headerRow.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        headerRow.addView(brandImage(false,true),LinearLayout.LayoutParams(dp(48),dp(48)))
        space(12,head)
        head.addView(homeText(title,32f,surface,true))
        space(8,head)
        head.addView(homeText(subtitle,16f,pale))
        val r=dp(36).toFloat()
        root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            background=GradientDrawable().apply{setColor(surface);cornerRadii=floatArrayOf(r,r,r,r,if(withNav)0f else r,if(withNav)0f else r,if(withNav)0f else r,if(withNav)0f else r)}
            setPadding(dp(14),dp(20),dp(14),dp(14))
        }
        outer.addView(root,LinearLayout.LayoutParams(-1,-2,1f))
        light=true
        status=text(message,14f,if(message.startsWith("Operacja niepotwierdzona"))amber else mutedInk)
        status.visibility=if(message.isBlank())View.GONE else View.VISIBLE
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private fun actionTile(title:String,subtitle:String,icon:Int,target:LinearLayout=root,action:()->Unit):Button {
        val label=android.text.SpannableString(title+"\n"+subtitle).apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD),0,title.length,0)
            setSpan(android.text.style.RelativeSizeSpan(.78f),title.length+1,length,0)
            setSpan(android.text.style.ForegroundColorSpan(mutedInk),title.length+1,length,0)
        }
        val tile=button(title,true,target,action=action)
        tile.apply {
            text=label;gravity=Gravity.START or Gravity.CENTER_VERTICAL;textSize=20f
            minHeight=dp(76);minimumHeight=dp(76);setPadding(dp(18),dp(10),dp(18),dp(10))
            background=StateListDrawable().apply{
                addState(intArrayOf(-android.R.attr.state_enabled),rounded(lightBg,26))
                addState(intArrayOf(android.R.attr.state_pressed),rounded(mint,26,green))
                addState(intArrayOf(),rounded(surface,26,Color.rgb(190,219,201)))
            }
            setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(mutedInk,ink)))
            val glyph=getDrawable(icon)?.mutate();glyph?.setBounds(0,0,dp(26),dp(26));glyph?.setTint(green)
            setCompoundDrawables(glyph,null,null,null);compoundDrawablePadding=dp(16)
            contentDescription=title+". "+subtitle
        }
        return tile
    }
    private fun activityTitle(kind:String)=when(kind){
        "ISSUE"->"Wpłata środków";"REDEEM"->"Wypłata środków";else->historyKind(kind)
    }
    private fun historyEntry(target:LinearLayout,rec:WalletRepository.PaymentHistoryRow):LinearLayout {
        val card=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(surface,mint)).apply{
                cornerRadius=dp(24).toFloat();setStroke(dp(1),Color.WHITE)
            }
            elevation=dp(3).toFloat();setPadding(dp(12),dp(12),dp(12),dp(12))
        }
        target.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
        val line=row(card)
        val icon=ImageView(this).apply{
            setImageResource(if(rec.kind=="REFRESH")pl.cherryjuice.otc.debug.R.drawable.ic_refresh else if(rec.incoming)pl.cherryjuice.otc.debug.R.drawable.ic_receive else pl.cherryjuice.otc.debug.R.drawable.ic_send)
            setColorFilter(green);background=rounded(Color.rgb(211,233,219),24);setPadding(dp(11),dp(11),dp(11),dp(11));scaleType=ImageView.ScaleType.FIT_CENTER
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(icon,LinearLayout.LayoutParams(dp(44),dp(44)).apply{rightMargin=dp(10)})
        val labels=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        line.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val amountLine=row(labels)
        amountLine.addView(homeText(activityTitle(rec.kind),17f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        val signed=rec.incoming||rec.state in setOf("DELIVERED","SIGNED_PENDING","SETTLED")
        val prefix=if(rec.kind=="REFRESH")"" else if(rec.incoming)"+" else if(signed)"−" else ""
        amountLine.addView(homeText(prefix+format(rec.amount)+" PLN",17f,if(rec.incoming&&rec.kind!="REFRESH")green else ink,true),LinearLayout.LayoutParams(-2,-2).apply{leftMargin=dp(6)})
        space(6,labels)
        val direction=when(rec.kind){"ISSUE"->"Wpłata";"REDEEM"->"Wypłata";"REFRESH"->"Odświeżenie";else->if(rec.incoming)"Odebrano" else if(signed)"Wysłano" else "Zlecenie"}
        labels.addView(homeText(direction+" · "+historyState(rec.state),13f,mutedInk))
        if(!signed)text("Kwota zlecenia, nie potwierdzony wydatek.",13f,amber,card)
        return card
    }
    private fun safeError(e:Throwable):String=if(e is pl.cherryjuice.otc.attestation.AttestationPolicyException)
        e.reason.description else e.message?.take(160)?.replace(Regex("[\\r\\n]")," ")?:e.javaClass.simpleName

    private suspend fun render(message:String="") {
        val c=setup.config()
        val wallet=runtime
        if(wallet==null) { renderSetup(c,message);return }
        paymentResult?.let { renderPaymentResult(it);return }
        val snapshot=withContext(Dispatchers.IO) {
            val trust=wallet.trust.current()
            val now=(System.currentTimeMillis()/1000).coerceAtLeast(0).toULong()
            val pending=wallet.wallet.pendingDeliveries()
            val pendingAmount=runCatching {
                ProtocolSchema.checkedSum(pending.map {
                    tx(it.transaction.copy()).body.outputs.first().amount
                })
            }.getOrNull()
            Snapshot(wallet.wallet.balance(),wallet.wallet.listCoins(),pending,
                trust.snapshot.version,trust.stale(now),wallet.wallet.resumableTransfers(),wallet.wallet.onlineIntents(),
                if(now>=trust.issuedAtSeconds)now-trust.issuedAtSeconds else null,
                wallet.identity.walletId in trust.snapshot.revokedWallets,
                wallet.identity.walletId.hex().take(12),pendingAmount,
                if(page==Page.SETTLEMENT)wallet.wallet.settlementProofs().size else null,
                wallet.wallet.incomingRecoveries(),
                if(page==Page.HISTORY||page==Page.HOME)wallet.wallet.paymentHistory() else emptyList(),
                ProofPolicy.from(trust.snapshot.currentSignedPolicy[0].dict()))
        }
        if(justRegistered) {
            screen()
            brandWordmark()
            space(40)
            text("Portfel jest gotowy",34f,bold=true,center=true)
            text("Certyfikat portfela i pakiet zaufania zostały zweryfikowane.",18f,pale,center=true)
            val card=panel()
            text("Dostępne środki",18f,pale,card)
            text(PaymentEngine.formatAmount(snapshot.balance)+" PLN",36f,target=card,bold=true)
            status=text(message.ifBlank{"Możesz odbierać płatności offline."},18f)
            button("Przejdź do portfela"){justRegistered=false;launchAction("Odczyt portfela…"){""}}
            return
        }
        screen()
        observedOnline=online()
        val home=page==Page.HOME
        if(home) {
            root.setPadding(dp(8),dp(12),dp(8),0)
            val top=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),0)}
            root.addView(top,LinearLayout.LayoutParams(-1,-2))
            homeHeader(top,snapshot)
            space(20,top)
            top.addView(homeText("Witaj, "+(c?.pseudonym?:""),32f,surface,true))
            status=text(message,14f,if(message.startsWith("Operacja niepotwierdzona"))Color.rgb(255,195,166) else pale,top)
            status.visibility=if(message.isBlank())View.GONE else View.VISIBLE
        } else {
            val (title,subtitle)=when(page) {
                Page.HISTORY->"Historia" to "Wszystkie operacje portfela"
                Page.PAYMENTS->"Płatności" to "Bezpośrednio między telefonami"
                Page.FUNDS->"Zarządzaj środkami" to "Portfel osobisty · PLN"
                Page.SETTLEMENT->"Rozliczenie" to "Prześlij dowody i wnioski do emitenta"
                Page.SETTINGS->"Bezpieczeństwo" to "Stan portfela i urządzenia"
                else->"Portfel" to "UnplugPay"
            }
            lightPage(title,subtitle,message,page in setOf(Page.HISTORY,Page.PAYMENTS))
        }
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        if(snapshot.blocked) {
            val card=panel()
            text("Portfel odwołany",22f,if(home)Color.rgb(255,195,166) else amber,card,true)
            text("Nowe płatności są zablokowane. Możesz przesłać dowody emitentowi.",18f,muted,card)
        }
        fun paymentButtons(target:LinearLayout=root,stacked:Boolean=false) {
            val actionRow=if(stacked)target else row(target)
            val pay:()->Unit={
            page=Page.PAYMENTS
            launchPayment("Wyszukiwanie odbiorcy…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false) { session ->
                    var confirmedAmount:ULong?=null
                    val result=engine.payWithDetails(this@WalletActivity,session){amount,name,change ->
                        val current=withContext(Dispatchers.IO){wallet.wallet.balance()}
                        confirmPayment(amount,name,change,if(current>=amount)current-amount else null).also {
                            if(it)confirmedAmount=amount
                        }
                    }
                    PaymentScreenResult.from(result,confirmedAmount)
                }
            }
        }
            val receive:()->Unit={
            page=Page.PAYMENTS
            launchPayment("Odbieranie…") {
                val amount=askAmount("Kwota do odebrania",minOf(snapshot.policy.holdMax,snapshot.policy.maxOutput))?:return@launchPayment PaymentScreenResult.cancelled()
                status.text="Oczekiwanie na płatnika · "+format(amount)+" PLN"
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(true,amount){ session->receivedResult(engine.receive(session,amount),wallet) }
            }
        }
            val sendButton=if(stacked)actionTile("Zapłać","Wyślij środki do odbiorcy",pl.cherryjuice.otc.debug.R.drawable.ic_send,actionRow,pay) else button("Zapłać",target=actionRow,weight=1f,action=pay)
            val receiveButton=if(stacked)actionTile("Odbierz","Przyjmij płatność",pl.cherryjuice.otc.debug.R.drawable.ic_receive,actionRow,receive) else button("Odbierz",true,actionRow,1f,receive)
            sendButton.isEnabled=!snapshot.blocked&&snapshot.balance>0uL;receiveButton.isEnabled=!snapshot.blocked
        }
        when(page) {
            Page.HOME -> {
                val upper=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(15),0,dp(15),0)}
                root.addView(upper,LinearLayout.LayoutParams(-1,-2))
                val balance=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(24),dp(14),dp(16))}
                upper.addView(balance,LinearLayout.LayoutParams(-1,-2))
                balance.addView(homeText("Portfel osobisty · "+if(online())"Online" else "Offline",18f,pale,true))
                space(6,balance)
                balance.addView(homeText("Dostępne środki",14f,pale))
                val amountRow=row(balance).apply {gravity=Gravity.BOTTOM}
                val amount=homeText(format(snapshot.balance),46f,surface,true).apply {
                    maxLines=1
                }
                amountRow.addView(amount,LinearLayout.LayoutParams(-2,-2))
                amountRow.addView(homeText("PLN",20f,surface,true),LinearLayout.LayoutParams(-2,-2).apply{leftMargin=dp(16);bottomMargin=dp(4)})
                space(8,balance)
                balance.addView(homeText("Wallet ID · "+snapshot.walletId.uppercase(),14f,pale))
                space(8,upper)
                paymentButtons(upper)
                space(20,upper)
                val recent=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL
                    background=GradientDrawable().apply {setColor(surface);cornerRadii=floatArrayOf(dp(36).toFloat(),dp(36).toFloat(),dp(36).toFloat(),dp(36).toFloat(),0f,0f,0f,0f)}
                    setPadding(dp(14),dp(20),dp(14),dp(6))
                }
                root.addView(recent,LinearLayout.LayoutParams(-1,-2,1f))
                val recentHeader=row(recent)
                recentHeader.addView(homeText("Ostatnia aktywność",21f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
                val all=Button(this).apply {
                    text="Zobacz wszystko";isAllCaps=false;textSize=12f;setTextColor(green)
                    typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
                    minHeight=dp(44);minimumHeight=dp(44);minWidth=0;minimumWidth=0
                    setPadding(dp(6),0,dp(4),0);background=rounded(Color.TRANSPARENT,16);stateListAnimator=null
                    setOnClickListener{navigate(Page.HISTORY)}
                }
                recentHeader.addView(all,LinearLayout.LayoutParams(-2,-2));buttons.add(all)
                if(snapshot.history.isEmpty())text("Brak zapisanych operacji",16f,mutedInk,recent)
                snapshot.history.take(2).forEach { rec ->
                    val entry=LinearLayout(this).apply {
                        orientation=LinearLayout.VERTICAL
                        background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(surface,mint)).apply{
                            cornerRadius=dp(24).toFloat();setStroke(dp(1),Color.WHITE)
                        }
                        elevation=dp(4).toFloat();setPadding(dp(14),dp(12),dp(14),dp(12))
                    }
                    recent.addView(entry,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
                    val line=row(entry)
                    val title=when(rec.kind){"ISSUE"->"Wpłata środków";"REDEEM"->"Wypłata środków";else->historyKind(rec.kind)}
                    line.addView(homeText(title,17f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
                    val signed=rec.incoming||rec.state in setOf("DELIVERED","SIGNED_PENDING","SETTLED")
                    val prefix=if(rec.kind=="REFRESH")"" else if(rec.incoming)"+" else if(signed)"−" else ""
                    val value=homeText(prefix+format(rec.amount)+" PLN",18f,if(rec.incoming&&rec.kind!="REFRESH")green else ink,true)
                    line.addView(value,LinearLayout.LayoutParams(-2,-2).apply{leftMargin=dp(8)})
                    space(8,entry)
                    val direction=when(rec.kind){"ISSUE"->"Wpłata";"REDEEM"->"Wypłata";"REFRESH"->"Odświeżenie";else->if(rec.incoming)"Odebrano" else if(signed)"Wysłano" else "Zlecenie"}
                    entry.addView(homeText(direction+" · "+historyState(rec.state),14f,mutedInk))
                }
                val spacer=View(this)
                recent.addView(spacer,LinearLayout.LayoutParams(1,dp(8),1f))
                button("Zarządzaj środkami",true,recent){navigate(Page.FUNDS)}.apply {
                    background=StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed),rounded(mint,24,green))
                        addState(intArrayOf(),rounded(surface,24,green))
                    }
                    setTextColor(green);setCompoundDrawables(null,null,null,null);text="Zarządzaj środkami"
                    val glyph=getDrawable(pl.cherryjuice.otc.debug.R.drawable.ic_transfer)?.mutate()
                    glyph?.setBounds(0,0,dp(20),dp(20));glyph?.setTint(green)
                    setCompoundDrawablesRelative(glyph,null,null,null);compoundDrawablePadding=dp(8);centerIconLabel(this)
                    textSize=16f;minHeight=dp(44);minimumHeight=dp(44)
                    layoutParams=LinearLayout.LayoutParams(-2,-2).apply{gravity=Gravity.CENTER_HORIZONTAL;topMargin=dp(8);bottomMargin=dp(8)}
                }
                if(snapshot.pending.isNotEmpty()||snapshot.signing.isNotEmpty()||snapshot.incoming.any{!it.accepted})
                    button("Sprawdź status transferu",true,recent){navigate(Page.PAYMENTS)}
                if(snapshot.stale)text("Pakiet zaufania nieaktualny · sprawdź stan operacji",12f,amber,recent)
            }
            Page.PAYMENTS -> {
                paymentButtons(stacked=true)
                space(14)
                text("Status transferów",21f,bold=true)
                val waiting=snapshot.incoming.filter{!it.accepted}
                if(snapshot.pending.isEmpty()&&snapshot.signing.isEmpty()&&waiting.isEmpty())
                    text("Brak transferów wymagających wznowienia.",18f,mutedInk)
                waiting.forEach { record ->
                    val card=panel()
                    text("Oczekujący odbiór",22f,amber,card,true)
                    text(format(record.amount)+" PLN",22f,target=card,bold=true)
                    text("Transfer "+record.txId.hex().take(12),16f,mutedInk,card)
                    button("Wznów odbiór",target=card) {
                        launchPayment("Wznawianie wybranej płatności…") {
                            val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                            useRadio(true){ session->
                                PaymentScreenResult.from(engine.receiveResume(session,record.txId),record.amount,recovery=true)
                            }
                        }
                    }
                }
        snapshot.pending.forEach { pending ->
            val card=panel()
            text("Oczekuje na dostarczenie",22f,amber,card,true)
            text("Transfer "+pending.txId.hex().take(12),16f,mutedInk,card)
            text("Podpis zapisany.",16f,mutedInk,card)
            text("Nie wysyłaj nowej płatności.",16f,amber,card,true)
            button("Wznów dostarczenie",target=card) {
            launchPayment("Wznawianie dostarczenia…") {
                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                useRadio(false){ session->PaymentScreenResult.from(engine.retry(session,pending),tx(pending.transaction.copy()).body.outputs.first().amount,recovery=true) }
            }
        }
            }
        snapshot.signing.forEach { plan ->
            val card=panel()
            text("Niedokończone podpisy",22f,amber,card,true)
            text(format(plan.amount)+" PLN · "+plan.peerName,18f,mutedInk,card)
            button("Dokończ tę płatność",target=card) {
                launchPayment("Kontynuowanie podpisów…") {
                    val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                    val result=engine.finishSigning(this@WalletActivity,plan){amount,name->
                        ask("Dokończ tę samą płatność",format(amount)+" PLN dla "+name)
                    }
                    PaymentScreenResult.from(result,plan.amount,recovery=true)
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
                val search=EditText(this).apply {
                    hint="Szukaj transakcji";setHintTextColor(mutedInk);setTextColor(ink)
                    textSize=16f;setSingleLine(true);inputType=InputType.TYPE_CLASS_TEXT
                    background=rounded(mint,28);setPadding(dp(16),dp(12),dp(16),dp(12))
                    minHeight=dp(48);contentDescription="Szukaj transakcji po ID, kwocie lub statusie"
                    val glyph=getDrawable(pl.cherryjuice.otc.debug.R.drawable.ic_search)?.mutate()
                    glyph?.setBounds(0,0,dp(18),dp(18));glyph?.setTint(mutedInk)
                    setCompoundDrawables(glyph,null,null,null);compoundDrawablePadding=dp(8)
                }
                root.addView(search,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
                val filters=row()
                val results=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
                var direction=0
                var query=""
                lateinit var all:Button
                lateinit var incoming:Button
                lateinit var outgoing:Button
                fun refreshHistory() {
                    if(work?.isActive==true && results.childCount>0)return
                    // Remove stale row controls from the activity-wide busy-state registry.
                    fun detachControls(view:View) {
                        if(view is Button)buttons.remove(view)
                        if(view is android.view.ViewGroup)for(i in 0 until view.childCount)detachControls(view.getChildAt(i))
                    }
                    detachControls(results)
                    results.removeAllViews()
                    val matches=snapshot.history.filter { rec ->
                        (direction==0||direction==1&&rec.incoming||direction==2&&!rec.incoming&&rec.kind!="REFRESH") &&
                            (query.isBlank()||rec.txId.hex().contains(query,true)||rec.peer.contains(query,true)||
                                format(rec.amount).contains(query,true)||historyState(rec.state).contains(query,true)||historyKind(rec.kind).contains(query,true))
                    }
                    if(matches.isEmpty())text("Brak pasujących płatności",16f,mutedInk,results)
                    matches.take(100).forEach { rec ->
                        val card=historyEntry(results,rec)
                        val details=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
                        card.addView(details,LinearLayout.LayoutParams(-1,-2))
                        button("Szczegóły",true,card){
                            details.visibility=if(details.visibility==View.VISIBLE)View.GONE else View.VISIBLE
                        }.apply{minHeight=dp(44);minimumHeight=dp(44);textSize=14f}
                        // Details retain the actual journal IDs, recorded time and ACK retry.
                        card.removeView(details);card.addView(details)
                        text("ID "+rec.txId.hex().take(12)+" · "+(if(rec.kind=="PAYMENT")"Portfel " else "")+rec.peer.take(12),14f,mutedInk,details)
                        text(rec.recordedAt?.let{DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(it))}
                            ?:"Data zapisu nieznana (starszy rekord)",14f,mutedInk,details)
                        if(rec.incoming&&rec.kind=="PAYMENT")button("Wyślij ponownie potwierdzenie",true,details) {
                            launchPayment("Odtwarzanie potwierdzenia…") {
                                val engine=PaymentEngine(this@WalletActivity,wallet,requireNotNull(c).profile)
                                useRadio(true){session->
                                    PaymentScreenResult.from(engine.receiveResume(session,rec.txId),rec.amount,recovery=true)
                                }
                            }
                        }
                    }
                    if(matches.size>100)text("Pokazano 100 pasujących płatności.",14f,mutedInk,results)
                    all.isSelected=direction==0;incoming.isSelected=direction==1;outgoing.isSelected=direction==2
                    all.contentDescription="Wszystkie"+if(direction==0)", wybrano" else ""
                    incoming.contentDescription="Wpływy"+if(direction==1)", wybrano" else ""
                    outgoing.contentDescription="Wydatki"+if(direction==2)", wybrano" else ""
                    listOf(all,incoming,outgoing).forEach {
                        it.background=rounded(if(it.isSelected)primary else mint,24)
                        it.setTextColor(if(it.isSelected)surface else ink)
                    }
                }
                all=button("Wszystkie",true,filters,1f){direction=0;refreshHistory()}
                incoming=button("Wpływy",true,filters,1f){direction=1;refreshHistory()}
                outgoing=button("Wydatki",true,filters,1f){direction=2;refreshHistory()}
                listOf(all,incoming,outgoing).forEach{it.textSize=13f;it.minHeight=dp(44);it.minimumHeight=dp(44);it.setPadding(dp(4),dp(6),dp(4),dp(6))}
                space(12)
                text("Ostatnie operacje",21f,bold=true)
                root.addView(results)
                search.addTextChangedListener(object:TextWatcher{
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){query=s?.toString().orEmpty();refreshHistory()}
                    override fun afterTextChanged(s:Editable?){}
                })
                refreshHistory()
                text("Daty oznaczają lokalny czas zapisu.",12f,mutedInk)
                val coins=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
                button("Monety i ich stany ("+snapshot.coins.size+")",true){
                    coins.visibility=if(coins.visibility==View.VISIBLE)View.GONE else View.VISIBLE
                }
                root.addView(coins)
                if(snapshot.coins.isEmpty())text("Brak zapisanych monet",16f,mutedInk,coins)
                snapshot.coins.takeLast(100).reversed().forEach { coin ->
                    val card=panel(coins)
                    text(format(coin.coin.output.amount)+" PLN",22f,target=card,bold=true)
                    text(stateLabel(coin.state),16f,mutedInk,card)
                    text("Moneta "+coin.coin.coinId.hex().take(12),14f,mutedInk,card)
                }
                button("Odśwież historię",true){navigate(Page.HISTORY)}
            }
            Page.FUNDS -> {
                val balance=panel()
                text("Portfel osobisty · PLN",18f,ink,balance,true)
                text(format(snapshot.balance)+" PLN",36f,ink,balance,true)
                text("Wallet ID · "+snapshot.walletId.uppercase(),14f,mutedInk,balance)
                if(!online())text("Brak Internetu. Możesz nadal wykonywać płatności offline.",16f,amber)
                space(10)
                val pendingTopup=setup.pendingTopup()
                val payuCard=panel()
                text("PayU Sandbox · TEST",14f,green,payuCard,true)
                text(if(pendingTopup==null)"Doładuj portfel" else "Oczekujące doładowanie",22f,ink,payuCard,true)
                if(pendingTopup!=null)text(format(pendingTopup.amount)+" PLN",30f,ink,payuCard,true)
                text(if(pendingTopup==null)"Wybierz kwotę i zapłać na bezpiecznej stronie testowej PayU. Nie są pobierane prawdziwe środki."
                    else "Wróć po płatności i sprawdź jej status. Nie musisz płacić drugi raz.",14f,mutedInk,payuCard)
                actionTile(if(pendingTopup==null)"Wpłać z PayU" else "Sprawdź doładowanie",
                    if(pendingTopup==null)"Płatność testowa online" else "Sprawdź lub wznów płatność",
                    pl.cherryjuice.otc.debug.R.drawable.ic_receive,payuCard) {
                    launchAction("Sprawdzanie doładowania PayU…") {
                        require(online()){"Wymagany Internet"}
                        val existing=setup.pendingTopup()
                        val pending=existing?:run {
                            require(setup.pendingMint()==null){"Istnieje niedokończona wcześniejsza emisja."}
                            val amount=askAmount("Wpłać z PayU",snapshot.policy.maxOutput)?:return@launchAction "Anulowano"
                            if(!ask("Doładowanie testowe",format(amount)+" PLN · PayU Sandbox. Otworzymy formularz płatności testowej.","Przejdź do PayU"))return@launchAction "Anulowano"
                            setup.beginTopup(amount)
                        }
                        continueTopup(wallet,pending,openCheckout=true,newOrder=existing==null)
                    }
                }.isEnabled=!snapshot.blocked && online()
        val available=snapshot.coins.filter{it.state==CoinState.AVAILABLE}
        run {
            listOf(OnlineKind.REDEEM to "Wypłać",OnlineKind.REFRESH to "Odśwież monetę").forEach { (kind,label)->
                actionTile(label,if(kind==OnlineKind.REDEEM)"Wykup monety przez emitenta" else "Skróć historię monety bez zmiany wartości",
                    if(kind==OnlineKind.REDEEM)pl.cherryjuice.otc.debug.R.drawable.ic_send else pl.cherryjuice.otc.debug.R.drawable.ic_refresh) {
                    launchAction(label+"…") {
                        require(online()) { "Wymagany Internet" }
                        val selected=chooseCoin(available)?:return@launchAction "Anulowano"
                        if(!ask(label,PaymentEngine.formatAmount(selected.coin.output.amount)+" PLN; podpis zużywa stary klucz."))
                            return@launchAction "Anulowano"
                        val op=OnlineOperations(this@WalletActivity,wallet,requireNotNull(c).profile)
                        val intent=op.prepare(kind,selected.coin.coinId)
                        page=Page.SETTLEMENT
                        if(op.authorize(this@WalletActivity,intent))"Podpisany wniosek zapisany — prześlij raport"
                        else "Wniosek niepewny lub klucz utracony; saldo nie zostało przywrócone"
                    }
                }.isEnabled=!snapshot.blocked && online() && available.isNotEmpty()
            }
        }
                text("Doładowanie przez PayU Sandbox, wykup i odświeżanie wymagają Internetu. Wszystkie środki są testowe.",14f,mutedInk)
                space(12)
                text("Pozostałe operacje",21f,bold=true)
                button("Rozliczenie wniosków",true){navigate(Page.SETTLEMENT)}
                button("Dane konta",true){navigate(Page.SETTINGS)}
            }
            Page.SETTLEMENT -> {
                val card=panel()
                text("Zapisane grafy dowodowe: "+(snapshot.proofCount?:0),18f,target=card)
                text("Wnioski online: "+snapshot.onlineIntents.size,18f,mutedInk,card)
                text("Liczba grafów nie jest liczbą nierozliczonych transakcji.",16f,mutedInk,card)
                snapshot.onlineIntents.forEach{ text(it.kind.name+" · "+it.state,16f,mutedInk,card) }
                if(!online())text("Połącz się z Internetem, aby rozliczyć operacje.",18f,mutedInk)
        snapshot.onlineIntents.filter{it.state=="PREPARED"}.forEach{intent->
            text(intent.kind.name+" · przygotowany",18f,mutedInk)
            button("Wznów przygotowany wniosek online"){
                launchAction("Wznawianie wniosku…"){
                    require(online()){"Wymagany Internet"}
                    val op=OnlineOperations(this@WalletActivity,wallet,requireNotNull(c).profile)
                    if(op.authorize(this@WalletActivity,intent))"Wniosek podpisany; prześlij raport" else "Podpis niepewny"
                }
            }.isEnabled=online() && !snapshot.blocked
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
        }.isEnabled=online()
                button("Wróć do portfela",true){navigate(Page.HOME)}
            }
            Page.SETTINGS -> {
                val card=panel()
                text("Portfel "+snapshot.walletId,18f,target=card,bold=true)
                text(if(snapshot.blocked)"Certyfikat: odwołany" else "Certyfikat: zarejestrowany, brak znanego odwołania",18f,mutedInk,card)
                text("Pakiet zaufania v"+snapshot.version+" · "+trustAge(snapshot.age),18f,mutedInk,card)
                if(snapshot.stale)text("Pakiet nieaktualny — ostrzeżenie, nie blokada płatności.",16f,amber,card)
                button("Rozlicz",true){navigate(Page.SETTLEMENT)}
                button("Odśwież saldo",true){navigate(Page.HOME)}
                text(if(secure())"Blokada ekranu aktywna" else "Brak bezpiecznej blokady ekranu",18f,mutedInk,card)
                text("Wyłączenie blokady ekranu może trwale unieważnić klucze monet.",18f,amber,card)
                button("Wróć do portfela",true){navigate(Page.HOME)}
            }
        }
        if(page in setOf(Page.HOME,Page.HISTORY,Page.PAYMENTS))navigation()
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
                                val age:ULong?,val blocked:Boolean,val walletId:String,val pendingAmount:ULong?,val proofCount:Int?,
                                val incoming:List<WalletRepository.IncomingRecovery>,
                                val history:List<WalletRepository.PaymentHistoryRow>,val policy:ProofPolicy)
    private fun historyKind(value:String)=when(value) {
        "ISSUE"->"Zasilenie"
        "REDEEM"->"Wykup"
        "REFRESH"->"Odświeżenie"
        else->"Płatność offline"
    }
    private fun historyState(value:String)=when(value) {
        "ACCEPTED"->"Zapisano"
        "SETTLED"->"Rozliczono"
        "BLOCKED"->"Zablokowano"
        "DELIVERED"->"Dostarczono"
        "SIGNED_PENDING"->"Podpisano · oczekuje na dostarczenie"
        "PREPARED"->"Przygotowano"
        "SIGNING"->"Podpisywanie"
        "CANCELLED"->"Anulowano przed podpisem"
        "UNCERTAIN"->"Niepewna"
        "LOST"->"Utracona"
        "QUARANTINED"->"Kwarantanna"
        else->value
    }
    private fun stateLabel(s:CoinState):String=when(s) {
        CoinState.AVAILABLE->"dostępna"
        CoinState.PREPARED,CoinState.SIGNING,CoinState.SIGNATURE_SAVED->"zablokowana do płatności"
        CoinState.SIGNED_PENDING->"wydana, oczekuje na dostarczenie"
        CoinState.DELIVERED,CoinState.SETTLED,CoinState.SPENT_KNOWN->"wydana"
        CoinState.UNCERTAIN->"niepewna — nie można wydać"
        CoinState.LOST->"utracona"
        CoinState.QUARANTINED->"kwarantanna"
    }
    private suspend fun receivedResult(result:PaymentOutcome,wallet:WalletRuntime):PaymentScreenResult {
        // Use the amount of the actual accepted coin, not the requested amount:
        // a peer may have resumed an earlier transfer instead.
        val amount=if(result is PaymentOutcome.Received)try {
            withContext(Dispatchers.IO){
                wallet.wallet.listCoins().firstOrNull{it.coin.coinId==result.coinId}?.coin?.output?.amount
            }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){null} else null
        return PaymentScreenResult.from(result,amount)
    }

    private fun dismissPaymentResult(destination:Page) {
        if(work?.isActive==true)return
        paymentResult=null;page=destination
        launchAction("Odczyt portfela…"){""}
    }
    private fun renderPaymentResult(result:PaymentScreenResult) {
        screen()
        lightPage("Płatności","Wynik operacji",back={dismissPaymentResult(Page.PAYMENTS)})
        val color=when(result.kind){
            PaymentScreenKind.SENT,PaymentScreenKind.RECEIVED->green
            PaymentScreenKind.PENDING,PaymentScreenKind.CANCELLED->amber
            PaymentScreenKind.ERROR->Color.rgb(180,35,24)
        }
        val icon=when(result.kind){
            PaymentScreenKind.SENT,PaymentScreenKind.RECEIVED->pl.cherryjuice.otc.debug.R.drawable.ic_result_check
            PaymentScreenKind.PENDING->pl.cherryjuice.otc.debug.R.drawable.ic_result_clock
            PaymentScreenKind.CANCELLED,PaymentScreenKind.ERROR->pl.cherryjuice.otc.debug.R.drawable.ic_result_close
        }
        val emblem=ImageView(this).apply{
            setImageResource(icon);setColorFilter(color);scaleType=ImageView.ScaleType.FIT_CENTER
            background=rounded(when(result.kind){
                PaymentScreenKind.SENT,PaymentScreenKind.RECEIVED->mint
                PaymentScreenKind.ERROR->Color.rgb(253,233,230)
                else->Color.rgb(255,244,221)
            },48)
            setPadding(dp(23),dp(23),dp(23),dp(23))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        space(20)
        root.addView(emblem,LinearLayout.LayoutParams(dp(96),dp(96)).apply{gravity=Gravity.CENTER_HORIZONTAL})
        space(16)
        status=text(result.title,30f,color,bold=true,center=true)
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        result.amount?.let{text(format(it)+" PLN",42f,ink,bold=true,center=true)}
        text(result.detail,16f,mutedInk,center=true)
        result.reference?.let {
            val receipt=panel()
            text("Identyfikator operacji",13f,mutedInk,receipt,center=true)
            text(it,16f,ink,receipt,true,true)
        }
        root.addView(View(this),LinearLayout.LayoutParams(1,dp(20),1f))
        val needsReview=result.kind==PaymentScreenKind.PENDING||result.kind==PaymentScreenKind.ERROR
        button(if(needsReview)"Sprawdź status transferów" else "Wróć do portfela"){
            dismissPaymentResult(if(needsReview)Page.PAYMENTS else Page.HOME)
        }
        button("Historia",true){dismissPaymentResult(Page.HISTORY)}
        if(needsReview)button("Wróć do portfela",true){dismissPaymentResult(Page.HOME)}
    }

    private fun secure()=getSystemService(KeyguardManager::class.java)?.isDeviceSecure==true
    private fun goStep(destination:Step) {
        hardwareCheck?.cancel();hardwareCheck=null
        if(destination!=Step.ISSUER)activationWaitingForNetwork=false
        step=destination
        renderSetup(setup.config(),"")
    }
    private fun check(label:String,value:Boolean,target:LinearLayout=root) {
        text((if(value)"✓  " else "—  ")+label,18f,if(value)green else amber,target)
    }
    private fun checkBox(label:String,checked:Boolean,changed:(Boolean)->Unit):CheckBox=CheckBox(this).apply {
        text=label;textSize=18f;setTextColor(uiTextColor)
        buttonTintList=ColorStateList.valueOf(primary);isChecked=checked
        minimumHeight=dp(48);setOnCheckedChangeListener { _,v->changed(v) }
        root.addView(this,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(8);bottomMargin=dp(8)})
    }
    private fun preflight()=AttestationPreflight(this,secure(),setup.config()?.minOsPatch?:IssuerDeployment.MIN_OS_PATCH)

    private suspend fun registerChecked():String {
        return try {
            runtime=setup.register { profile ->
                // Recheck the exact issuer-validated profile without signing.
                preflight().inspectProfile(profile).compatible
            }
            justRegistered=true
            "Portfel zarejestrowany"
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            val apiRejection=generateSequence<Throwable>(e){it.cause}.filterIsInstance<IssuerHttpException>().any{it.policyCode!=null}
            if(apiRejection)"Niekompatybilne" else "Nie udało się aktywować portfela. Spróbuj ponownie."
        }
    }
    /** Dedicated first-run landing; setup and device qualification are unchanged. */
    private fun renderWelcome(message:String) {
        screen()
        root.setPadding(dp(24),dp(20),dp(24),dp(20))
        brandWordmark(onDark=true,width=212)
        space(20)
        val art=ImageView(this).apply {
            setImageResource(pl.cherryjuice.otc.debug.R.drawable.welcome_transfer_illustration)
            scaleType=ImageView.ScaleType.FIT_CENTER
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(art,LinearLayout.LayoutParams(-1,dp(190)))
        space(12)
        val eyebrow=text("PŁATNOŚCI OFFLINE",12f,Color.rgb(217,243,224),bold=true)
        eyebrow.letterSpacing=.15f
        val title=text("Płać. Nawet\nbez internetu.",40f,surface,bold=true)
        title.letterSpacing=-.045f
        title.setLineSpacing(0f,1.02f)
        text("Wysyłaj i odbieraj środki bezpośrednio między telefonami, także gdy sieć jest niedostępna.",17f,pale)
        status=text(message,16f,pale)
        status.visibility=if(message.isBlank())View.GONE else View.VISIBLE
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        root.addView(View(this),LinearLayout.LayoutParams(1,dp(18),1f))
        val footer=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=rounded(surface,32)
            setPadding(dp(18),dp(16),dp(18),dp(12))
        }
        root.addView(footer,LinearLayout.LayoutParams(-1,-2))
        text("Przygotuj portfel na każdą sytuację",18f,ink,footer,true)
        text("Internet jest potrzebny tylko do pierwszej rejestracji i operacji online.",14f,mutedInk,footer)
        val start=button("Utwórz portfel",target=footer){goStep(Step.HARDWARE)}
        start.minimumHeight=dp(60);start.minHeight=dp(60)
        val arrow=getDrawable(pl.cherryjuice.otc.debug.R.drawable.ic_forward)?.mutate()
        arrow?.setBounds(0,0,dp(22),dp(22));arrow?.setTint(surface)
        start.setCompoundDrawablesRelative(null,null,arrow,null)
        start.compoundDrawablePadding=dp(8);centerIconLabel(start)
    }

    private fun renderSetup(c:SetupConfig?,message:String) {
        hardwareCheck?.cancel();hardwareCheck=null
        if(c!=null) {
            screen(true)
            brandWordmark()
            heading("Dokończ rejestrację","Aktywacja portfela u emitenta")
            status=text(message.ifBlank{"Rejestracja wymaga połączenia z emitentem."},18f,
                if(message.isNotBlank())Color.rgb(180,35,24) else muted)
            status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            val card=panel()
            text(c.pseudonym,24f,target=card,bold=true)
            check("Bezpieczna blokada ekranu",secure(),card)
            check("Internet dostępny",online(),card)
            button("Zarejestruj / wznów rejestrację") {
                launchAction("Rejestrowanie…") {
                    require(online()){"Połącz się z Internetem"}
                    require(secure()){"Ustaw bezpieczną blokadę ekranu"}
                    registerChecked()
                }
            }
            button("Ustaw blokadę ekranu",true){openSecuritySettings()}
            button("Sprawdź ponownie",true){renderSetup(c,"")}
            // Registration is an issuer-policy check, not the initial hardware diagnostic.
            // Retrying performs the full check again; do not dump Android declarations here.
            return
        }
        if(step==Step.WELCOME) {renderWelcome(message);return}
        screen(true)
        brandWordmark()
        if(step!=Step.WELCOME) {
            val index=step.ordinal
            text("Krok "+index+" z 4",16f,muted,bold=true)
            val progress=row()
            repeat(4){i->
                progress.addView(View(this).apply{background=rounded(if(i<index)primary else Color.rgb(217,230,221),4)},
                    LinearLayout.LayoutParams(0,dp(5),1f).apply{rightMargin=dp(5)})
            }
        }
        status=text(message,18f,muted)
        when(step) {
            Step.WELCOME -> Unit // Rendered separately above.
            Step.HARDWARE -> {
                heading("Sprawdźmy Twój telefon","")
                val card=panel()
                space(24,card)
                val result=text("Sprawdzanie…",30f,target=card,bold=true,center=true)
                result.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
                val spinner=ProgressBar(this).apply {isIndeterminate=true;indeterminateTintList=ColorStateList.valueOf(primary)}
                card.addView(spinner,LinearLayout.LayoutParams(dp(42),dp(42)).apply{gravity=Gravity.CENTER_HORIZONTAL})
                space(24,card)
                val next=button("Kontynuuj"){goStep(Step.PROFILE)}
                val retry=button("Sprawdź ponownie",true){goStep(Step.HARDWARE)}
                val lock=button("Ustaw blokadę ekranu",true){openSecuritySettings()}
                next.visibility=View.GONE;retry.visibility=View.GONE;lock.visibility=View.GONE
                button("Wróć",true){goStep(Step.WELCOME)}
                if(!secure()||!online()) {
                    spinner.visibility=View.GONE
                    result.text="Nie można sprawdzić zgodności"
                    result.setTextColor(amber)
                    if(!secure())lock.visibility=View.VISIBLE
                    else status.text="Połącz się z Internetem."
                    retry.visibility=View.VISIBLE
                } else {
                    hardwareCheck=scope.launch {
                        val verdict=try { DeviceCompatibility.check(this@WalletActivity) }
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){null}
                        ensureActive()
                        if(step!=Step.HARDWARE)return@launch
                        spinner.visibility=View.GONE
                        result.text=when(verdict){true->"Kompatybilne";false->"Niekompatybilne";null->"Nie można sprawdzić zgodności"}
                        result.setTextColor(when(verdict){true->green;false->Color.rgb(180,35,24);null->amber})
                        next.visibility=if(verdict==true)View.VISIBLE else View.GONE
                        retry.visibility=if(verdict==true)View.GONE else View.VISIBLE
                    }
                }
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
                    else { goStep(Step.ISSUER); activateNewWallet() }
                }
                button("Wróć",true){goStep(Step.PROFILE)}
            }
            Step.ISSUER -> {
                heading("Aktywuj portfel","Połączymy Cię automatycznie z UnplugPay.")
                check("Internet dostępny",online())
                text("Pseudonim: "+draftName,18f,muted)
                if(!online())text("Połącz się z Internetem, aby aktywować portfel.",18f,amber)
                button("Aktywuj portfel"){activateNewWallet()}
                button("Wróć",true){goStep(Step.SECURITY)}
            }
        }
    }
    private fun activateNewWallet() {
        if(!online()) {
            activationWaitingForNetwork=true
            status.text="Połącz się z Internetem. Aktywacja rozpocznie się automatycznie."
            return
        }
        activationWaitingForNetwork=false
        launchAction("Łączenie z UnplugPay…") {
            require(online()){"Połącz się z Internetem"}
            require(securityAccepted&&secure()){"Wymagana blokada ekranu i akceptacja ostrzeżenia"}
            // Provisional profile until registration chooses the issuer-validated profile.
            val conf=IssuerDeployment.setup(draftName,HardwareProfile.TEE)
            withContext(Dispatchers.IO){setup.configure(conf)}
            registerChecked()
        }
    }
    private fun openSecuritySettings() {
        returningFromSecurity=true
        startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
    }
    private suspend fun continueTopup(wallet:WalletRuntime,pending:PendingTopup,openCheckout:Boolean,newOrder:Boolean=false):String {
        val client=PayuClient(this,setup,wallet)
        // Recreate only the same durable order ID; after an ambiguous response PayU deduplicates extOrderId.
        val result=if(openCheckout)client.create(pending) else client.status(pending)
        return when(result.state) {
            TopupState.COMPLETED,TopupState.CONSUMED -> {
                if(result.state==TopupState.COMPLETED || setup.pendingMint()!=null) {
                    MintClient(this,setup,wallet).mint(pending.amount,pending.id)
                }
                setup.clearTopup()
                "Doładowanie PayU potwierdzone · "+format(pending.amount)+" PLN testowe"
            }
            TopupState.REJECTED -> {setup.clearTopup();"Doładowanie odrzucone przed utworzeniem płatności. Sprawdź limit portfela lub spróbuj później."}
            TopupState.CANCELED -> {setup.clearTopup();"Płatność PayU anulowana. Saldo bez zmian."}
            TopupState.CREATING -> "Tworzenie zamówienia niepotwierdzone. Sprawdź doładowanie ponownie — nie twórz drugiej płatności."
            TopupState.WAITING_FOR_CONFIRMATION -> "PayU oczekuje na potwierdzenie. Saldo bez zmian."
            TopupState.PENDING -> {
                val url=result.checkoutUrl
                if(openCheckout&&url!=null&&(newOrder||ask("Płatność oczekująca","Możesz wrócić do tej samej płatności testowej.","Otwórz PayU","Później"))) {
                    returningFromPayu=true
                    startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                    "Dokończ płatność na stronie PayU i wróć do aplikacji."
                } else "PayU jeszcze nie potwierdziło płatności. Saldo bez zmian."
            }
        }
    }
    override fun onResume() {
        super.onResume()
        if(returningFromPayu&&::setup.isInitialized&&work?.isActive!=true&&online()) {
            returningFromPayu=false
            val wallet=runtime;val pending=setup.pendingTopup()
            if(wallet!=null&&pending!=null){page=Page.FUNDS;launchAction("Sprawdzanie płatności PayU…"){continueTopup(wallet,pending,openCheckout=false)}}
        }
        if(returningFromSecurity&&::setup.isInitialized&&runtime==null&&work?.isActive!=true) {
            returningFromSecurity=false;renderSetup(setup.config(),"")
        }
    }
    @Deprecated("Native Activity back navigation")
    override fun onBackPressed() {
        if(step==Step.HARDWARE&&runtime==null&&setup.config()==null) {
            goStep(Step.WELCOME);return
        }
        if(work?.isActive==true) {
            discoveryCancel?.let{it();return}
            if(radio!=null)confirmInterrupt()
            else status.text="Operacja w toku."
            return
        }
        if(paymentResult!=null){dismissPaymentResult(Page.PAYMENTS);return}
        if(runtime!=null&&(page!=Page.HOME||justRegistered)) {
            justRegistered=false;navigate(Page.HOME);return
        }
        if(runtime==null&&setup.config()==null&&step!=Step.WELCOME) {
            goStep(Step.entries[step.ordinal-1]);return
        }
        super.onBackPressed()
    }
    private fun launchPayment(label:String,action:suspend ()->PaymentScreenResult) {
        launchAction(label,paymentFlow=true) {
            paymentResult=action()
            ""
        }
    }
    private fun launchAction(label:String,paymentFlow:Boolean=false,action:suspend ()->String) {
        if(work?.isActive==true)return
        val previousButtons=buttons.associateWith{it.isEnabled}
        buttons.forEach { it.isEnabled=false };status.visibility=View.VISIBLE;status.text=label
        work=scope.launch {
            val message=try { action() }
                catch(e:TimeoutCancellationException){
                    if(!paymentFlow)throw e
                    // A nested transport timeout is not a cancellation of this Activity job.
                    ensureActive()
                    paymentResult=PaymentScreenResult.error("Przekroczono czas oczekiwania.");""
                }
                catch(e:CancellationException){throw e}
                catch(e:Exception) {
                    if(paymentFlow){paymentResult=PaymentScreenResult.error(paymentError(e));""}
                    else "Operacja niepotwierdzona: "+safeError(e)
                }
            finally { discoveryCancel=null;radio?.close();radio=null }
            try { render(message) } catch(e:CancellationException){throw e} catch(e:Exception) {
                status.text="Błąd odczytu: "+safeError(e)
                previousButtons.forEach { (button,enabled)->if(button in buttons)button.isEnabled=enabled }
            }
        }
        afterWork()
    }
    private fun paymentError(e:Exception):String=when(e.message){
        "Insufficient available funds"->"Za mało dostępnych środków."
        "Brak uprawnień komunikacji w pobliżu","Nearby permissions missing"->"Brak uprawnień do połączeń z urządzeniami w pobliżu."
        "Connection rejected"->"Drugi telefon odrzucił połączenie."
        "Nearby disconnected","Transport closed","Payload failed"->"Połączenie z drugim telefonem zostało przerwane."
        else->"Nie udało się potwierdzić operacji."
    }
    private fun confirmInterrupt() {
        AlertDialog.Builder(this).setTitle("Przerwać połączenie?")
            .setMessage("Przerwanie połączenia nie cofa podpisanych płatności. Przed kolejną próbą sprawdź status transferów.")
            .setNegativeButton("Kontynuuj",null)
            .setPositiveButton("Przerwij"){_,_->radio?.close()}.show()
    }

    private suspend fun useRadio(receiver:Boolean,amount:ULong?=null,action:suspend(TransportSession)->PaymentScreenResult):PaymentScreenResult {
        require(permissions()) { "Brak uprawnień komunikacji w pobliżu" }
        val adapter=NearbyTransport(this);radio=adapter
        var cancelled=false
        var searching=true
        val cancel:()->Unit={
            if(searching&&!cancelled) {
                cancelled=true
                status.text="Anulowanie wyszukiwania…"
                adapter.close()
            }
        }
        discoveryCancel=cancel
        val radar=DiscoveryRadarView(this,green)
        try {
            screen()
            lightPage(if(receiver)"Odbierz" else "Zapłać","Płatność bez internetu",back={
                if(searching)cancel() else confirmInterrupt()
            })
            if(amount!=null)text(format(amount)+" PLN",40f,ink,bold=true,center=true)
            space(12)
            root.addView(radar,LinearLayout.LayoutParams(-1,dp(224)).apply{gravity=Gravity.CENTER_HORIZONTAL})
            space(8)
            status=text(if(receiver)"Oczekiwanie na płatnika…" else "Wyszukiwanie odbiorcy…",25f,ink,bold=true,center=true)
            status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            val hint=text("Zbliż telefony do siebie i otwórz UnplugPay na drugim urządzeniu.",16f,mutedInk,center=true)
            root.addView(View(this),LinearLayout.LayoutParams(1,dp(20),1f))
            val stop=button("Anuluj wyszukiwanie",true){cancel()}
            val session=try {
                if(receiver)adapter.advertise() else adapter.discover()
            } catch(e:TimeoutCancellationException){
                currentCoroutineContext().ensureActive()
                return if(cancelled)PaymentScreenResult.cancelled() else PaymentScreenResult.searchError("Nie znaleziono drugiego telefonu.")
            } catch(e:CancellationException){throw e}
            catch(e:Exception){
                return if(cancelled)PaymentScreenResult.cancelled() else PaymentScreenResult.searchError(paymentError(e))
            }
            if(cancelled)return PaymentScreenResult.cancelled()
            searching=false;discoveryCancel=null;radar.setScanning(false)
            stop.isEnabled=false;stop.visibility=View.GONE
            status.text="Znaleziono urządzenie"
            hint.text="Porównaj kod połączenia na obu telefonach."
            connectionToken=session.authToken
            val ok=confirmConnection(session.authToken)
            if(!ok){
                try { session.accept(false) }catch(e:CancellationException){throw e}catch(_:Exception){}
                return PaymentScreenResult.cancelled()
            }
            session.accept(true)
            status.text="Weryfikowanie płatności…"
            hint.text="Poczekaj na potwierdzenie operacji. Nie zamykaj aplikacji."
            return action(session)
        } finally {
            radar.setScanning(false);discoveryCancel=null;adapter.close();radio=null;connectionToken=null
        }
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
            val labels=coins.map{PaymentEngine.formatAmount(it.coin.output.amount)+" PLN · "+it.coin.coinId.hex().take(8)}
            val dialog=AlertDialog.Builder(this@WalletActivity).setTitle("Wybierz monetę")
                .setItems(labels.toTypedArray()){_,index->if(c.isActive)c.resume(coins[index])}
                .setNegativeButton("Anuluj"){_,_->if(c.isActive)c.resume(null)}
                .setOnCancelListener{if(c.isActive)c.resume(null)}.create()
            dialog.show();c.invokeOnCancellation{runOnUiThread{dialog.dismiss()}}
        }
    }
    /** Full-height native sheet: scrollable content and separate bottom CTA. No IME needed for amounts. */
    private data class Sheet(val dialog:Dialog,val body:LinearLayout,val footer:LinearLayout)
    private fun paymentSheet(title:String,subtitle:String):Sheet {
        val dialog=Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val frame=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;background=brandGradient()
            setPadding(dp(8),dp(12),dp(8),dp(8))
        }
        val head=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),dp(18))}
        val close=Button(this).apply{
            text="";isAllCaps=false;gravity=Gravity.CENTER;includeFontPadding=false
            val arrow=getDrawable(pl.cherryjuice.otc.debug.R.drawable.ic_back)?.mutate()
            arrow?.setBounds(0,0,dp(24),dp(24));arrow?.setTint(surface)
            setCompoundDrawables(null,arrow,null,null);setTextColor(surface)
            background=rounded(Color.argb(48,255,255,255),24);backgroundTintList=null;stateListAnimator=null
            minHeight=0;minimumHeight=0;minWidth=0;minimumWidth=0;setPadding(0,0,0,0)
            contentDescription="Anuluj i wróć";setOnClickListener{dialog.cancel()}
        }
        val headerRow=row(head)
        headerRow.addView(close,LinearLayout.LayoutParams(dp(48),dp(48)))
        headerRow.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        headerRow.addView(brandImage(false,true),LinearLayout.LayoutParams(dp(48),dp(48)))
        space(12,head)
        head.addView(homeText(title,30f,surface,true));space(6,head)
        head.addView(homeText(subtitle,16f,pale))
        frame.addView(head,LinearLayout.LayoutParams(-1,-2))
        val sheet=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=rounded(surface,36);setPadding(dp(12),dp(14),dp(12),dp(18))}
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val scroll=ScrollView(this).apply {isFillViewport=true;isVerticalScrollBarEnabled=false;addView(body)}
        val footer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        sheetTargets[body]=true;sheetTargets[footer]=true
        sheet.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        sheet.addView(footer,LinearLayout.LayoutParams(-1,-2))
        frame.addView(sheet,LinearLayout.LayoutParams(-1,0,1f))
        dialog.setContentView(frame)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(forest));setDecorFitsSystemWindows(false)
            insetsController?.setSystemBarsAppearance(0,WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        }
        frame.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            view.setPadding(dp(8)+bars.left,dp(12)+bars.top,dp(8)+bars.right,dp(8)+maxOf(bars.bottom,ime.bottom))
            insets
        }
        return Sheet(dialog,body,footer)
    }
    private fun showSheet(sheet:Sheet) {
        sheet.dialog.show()
        sheet.dialog.window?.setLayout(-1,-1)
        sheet.dialog.window?.decorView?.requestApplyInsets()
    }
    private suspend fun confirmConnection(token:String):Boolean=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val sheet=paymentSheet("Połącz telefony","Porównaj kod na obu ekranach")
            fun finish(ok:Boolean) { if(c.isActive)c.resume(ok);sheet.dialog.dismiss() }
            val card=panel(sheet.body)
            text("Kod połączenia",16f,mutedInk,card,true,true)
            text(token,40f,green,card,true,true)
            text("Ten kod potwierdza połączenie, a nie płatność. Kontynuuj wyłącznie przy identycznych kodach.",18f,mutedInk,sheet.body)
            button("Kody identyczne",target=sheet.footer){finish(true)}
            button("Kody różne / anuluj",true,sheet.footer){finish(false)}
            sheet.dialog.setOnCancelListener{if(c.isActive)c.resume(false)}
            showSheet(sheet)
            c.invokeOnCancellation{runOnUiThread{sheet.dialog.dismiss()}}
        }
    }
    private suspend fun confirmPayment(amount:ULong,name:String,change:ULong,remaining:ULong?):Boolean=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val sheet=paymentSheet("Potwierdź płatność","Sprawdź kwotę i kod połączenia")
            fun finish(ok:Boolean) { if(c.isActive)c.resume(ok);sheet.dialog.dismiss() }
            val card=panel(sheet.body)
            text("Kwota płatności",16f,mutedInk,card,true)
            text(format(amount)+" PLN",44f,ink,card,true)
            text("Odbiorca: "+name,20f,ink,card,true)
            text("Kod połączenia: "+(connectionToken?:"—"),20f,ink,card,true)
            text("Reszta z wybranych monet: "+format(change)+" PLN",18f,mutedInk,card)
            text("Przewidywane saldo po płatności: "+(remaining?.let{format(it)+" PLN"}?:"nieznane"),18f,mutedInk,card)
            val warning=panel(sheet.body)
            text("Płatność jest nieodwracalna",20f,amber,warning,true)
            text("Potwierdź tylko po sprawdzeniu odbiorcy, kwoty i kodu. System poprosi o autoryzację podpisu.",16f,mutedInk,warning)
            text("Anulowanie teraz nie tworzy podpisu płatności.",14f,mutedInk,warning)
            button("Potwierdź i zapłać",target=sheet.footer){finish(true)}
            button("Anuluj przed podpisem",true,sheet.footer){finish(false)}
            sheet.dialog.setOnCancelListener{if(c.isActive)c.resume(false)}
            showSheet(sheet)
            c.invokeOnCancellation{runOnUiThread{sheet.dialog.dismiss()}}
        }
    }
    private suspend fun askAmount(title:String,limit:ULong):ULong?=withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c ->
            val receiving=title=="Kwota do odebrania"
            val sheet=paymentSheet(if(receiving)"Odbierz" else title,if(receiving)"Wpisz kwotę do odebrania" else "Zasilenie portfela przez emitenta")
            var raw="0"
            fun finish(value:ULong?) {if(c.isActive)c.resume(value);sheet.dialog.dismiss()}
            space(16,sheet.body)
            val display=text("0 PLN",46f,ink,sheet.body,true,true)
            text("Kwota płatności",16f,mutedInk,sheet.body,center=true)
            text("Limit: "+format(limit)+" PLN",14f,mutedInk,sheet.body,center=true)
            val error=text("Podaj dodatnią kwotę.",16f,amber,sheet.body)
            error.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            val confirm=button("Potwierdź kwotę",target=sheet.footer){
                val value=runCatching{parseAmount(raw.trimEnd(','))}.getOrNull()
                if(value!=null&&value<=limit)finish(value)
            }
            button("Anuluj",true,sheet.footer){finish(null)}
            fun update() {
                display.text=raw+" PLN"
                val amount=runCatching{parseAmount(raw.trimEnd(','))}.getOrNull()
                confirm.isEnabled=amount!=null&&amount<=limit
                error.text=when { amount==null->"Podaj dodatnią kwotę.";amount>limit->"Kwota przekracza limit.";else->"" }
            }
            fun append(key:String) {
                when(key) {
                    "⌫"->raw=raw.dropLast(1).ifEmpty{"0"}
                    ",","."->if(!raw.contains(','))raw+=","
                    else->{
                        val decimal=raw.substringAfter(',',"")
                        if(key.length==1&&key[0] in '0'..'9'&&
                            ((!raw.contains(',')&&raw.length<16)||(raw.contains(',')&&decimal.length<2)))
                            raw=if(raw=="0")key else raw+key
                    }
                }
                update()
            }
            listOf(listOf("1","2","3"),listOf("4","5","6"),listOf("7","8","9"),listOf(",","0","⌫")).forEach { keys ->
                val row=row(sheet.body)
                keys.forEach { key->
                    button(key,true,row,1f){append(key)}.apply {
                        textSize=30f;typeface=Typeface.create("sans-serif",Typeface.BOLD)
                        minimumHeight=dp(68);minHeight=dp(68)
                        background=StateListDrawable().apply{
                            addState(intArrayOf(android.R.attr.state_pressed),rounded(Color.rgb(211,233,219),22))
                            addState(intArrayOf(),rounded(lightBg,22))
                        }
                        setTextColor(ink)
                        if(key=="⌫")contentDescription="Usuń ostatni znak" else if(key==",")contentDescription="Separator dziesiętny"
                    }
                }
            }
            sheet.dialog.setOnKeyListener { _,key,event ->
                if(event.action!=android.view.KeyEvent.ACTION_DOWN)false
                else if(key==android.view.KeyEvent.KEYCODE_DEL){append("⌫");true}
                else {
                    val char=event.unicodeChar.toChar()
                    if(char in '0'..'9'||char==','||char=='.'){append(char.toString());true}else false
                }
            }
            update()
            sheet.dialog.setOnCancelListener{if(c.isActive)c.resume(null)}
            showSheet(sheet)
            c.invokeOnCancellation{runOnUiThread{sheet.dialog.dismiss()}}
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
    override fun onStart() {
        super.onStart()
        foregroundActive=true
        val manager=getSystemService(ConnectivityManager::class.java)?:return
        val callback=object:ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities)=refreshConnectivity()
            override fun onLost(network:Network)=refreshConnectivity()
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback=callback }
        refreshConnectivity()
    }
    private fun afterWork() {
        work?.invokeOnCompletion {
            scope.launch { yield(); drainNetworkTasks() }
        }
    }

    private fun drainNetworkTasks() {
        if(!foregroundActive || work?.isActive==true)return
        val wallet=runtime
        if(wallet==null) {
            if(activationWaitingForNetwork && step==Step.ISSUER && securityAccepted &&
                setup.config()==null && online())activateNewWallet()
            return
        }
        if(justRegistered||paymentResult!=null)return
        if(pendingIssuerSync && online()) {
            pendingIssuerSync=false
            val config=setup.config()
            // Never silently upload an existing wallet to a different issuer.
            if(config!=null && IssuerDeployment.matches(config)) {
                launchAction("Synchronizacja portfela…") {
                    val uploaded=IssuerSync(this@WalletActivity,wallet,IssuerHttpClient(config.url)).run()
                    if(uploaded)"Zsynchronizowano zaufanie i raport rozliczeniowy"
                    else "Zsynchronizowano pakiet zaufania"
                }
                return
            }
        }
        if(observedOnline!=online() && page in listOf(Page.HOME,Page.FUNDS,Page.SETTLEMENT))
            navigate(page)
    }

    private fun refreshConnectivity() {
        runOnUiThread {
            if(!foregroundActive)return@runOnUiThread
            val connected=online()
            if(connected && !lastNetworkOnline)pendingIssuerSync=true
            lastNetworkOnline=connected
            drainNetworkTasks()
        }
    }
    override fun onStop() {
        foregroundActive=false
        lastNetworkOnline=false
        networkCallback?.let { callback ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
        }
        networkCallback=null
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
