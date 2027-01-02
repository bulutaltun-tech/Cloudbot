package com.bulut.cloudbot.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bulut.cloudbot.R

/** The only programmatic View styling and component factory. No application state or engine. */
class CloudUi(private val ctx: Context, val dark: Boolean, paletteOverride: CloudPalette? = null) {
    val palette = paletteOverride ?: if (dark) CloudTokens.dark else CloudTokens.light
    fun dp(value: Int): Int = (value * ctx.resources.displayMetrics.density + .5f).toInt()
    private fun shape(color: Int, radius: Int, border: Boolean = false) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border) setStroke(dp(CloudTokens.stroke), palette.border)
    }
    private fun interactive(color: Int, radius: Int, border: Boolean = false) =
        RippleDrawable(ColorStateList.valueOf(palette.ripple), shape(color, radius, border), shape(-1, radius))
    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun text(value: String, style: CloudTextStyle = CloudTextStyle.BODY) = TextView(ctx).apply {
        text = value; textSize = style.sp
        setTextColor(if (style.muted) palette.muted else palette.text)
        if (style.bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }
    fun icon(resource: Int, tint: Int = palette.text) = ImageView(ctx).apply {
        setImageResource(resource); setColorFilter(tint); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(CloudTokens.icon), dp(CloudTokens.icon))
    }
    fun button(label: String, kind: CloudKind = CloudKind.PRIMARY, size: CloudSize = CloudSize.NORMAL, action: () -> Unit) =
        Button(ctx).apply {
            text = label; textSize = 15f; isAllCaps = false; setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            val (bg, fg) = when(kind) {
                CloudKind.PRIMARY -> palette.primary to palette.onPrimary
                CloudKind.SECONDARY -> palette.surfaceAlt to palette.text
                CloudKind.DANGER -> palette.danger to palette.onDanger
            }
            background = interactive(bg, CloudTokens.radiusButton, kind == CloudKind.SECONDARY)
            setTextColor(fg); minimumHeight = dp(size.height); minHeight = dp(size.height)
            setPadding(dp(12), dp(8), dp(12), dp(8)); stateListAnimator = null
            setOnClickListener { action() }
        }
    fun card() = column().apply {
        background = shape(palette.surface, CloudTokens.radiusCard, true)
        val pad = dp(CloudTokens.cardPadding); setPadding(pad,pad,pad,pad)
    }
    fun chip(label: String) = text(label, CloudTextStyle.CAPTION).apply {
        background = shape(palette.surfaceAlt, CloudTokens.radiusChip)
        setPadding(dp(10),dp(6),dp(10),dp(6))
    }
    fun input(hintValue: String) = EditText(ctx).apply {
        hint = hintValue; textSize = CloudTextStyle.BODY.sp
        setTextColor(palette.text); setHintTextColor(palette.muted)
        background = shape(palette.surface, CloudTokens.radiusButton, true)
        minHeight = dp(CloudSize.NORMAL.height); setPadding(dp(12),dp(8),dp(12),dp(8))
    }
    fun check(label:String,checked:Boolean,changed:(Boolean)->Unit) = android.widget.CheckBox(ctx).apply {
        text=label;isChecked=checked;setTextColor(palette.text)
        buttonTintList=ColorStateList.valueOf(palette.primary)
        minHeight=dp(48)
        setOnCheckedChangeListener { _,value -> changed(value) }
    }
    fun divider() = View(ctx).apply { setBackgroundColor(palette.border); layoutParams = LinearLayout.LayoutParams(-1,dp(1)) }
    fun add(parent: LinearLayout, child: View, gap: Int = CloudTokens.spacing) {
        parent.addView(child, LinearLayout.LayoutParams(-1,-2).apply { topMargin = if (parent.childCount == 0) 0 else dp(gap) })
    }
    fun setting(label: String, value: String, glyph: Int, action: () -> Unit): LinearLayout = row().apply {
        background = interactive(palette.surface, CloudTokens.radiusButton)
        minimumHeight = dp(56); setPadding(dp(8),dp(12),dp(8),dp(12))
        addView(icon(glyph), LinearLayout.LayoutParams(dp(24),dp(24)))
        addView(text(label), LinearLayout.LayoutParams(0,-2,1f).apply { marginStart = dp(12) })
        addView(text(value, CloudTextStyle.CAPTION)); isFocusable = true; setOnClickListener { action() }
    }
    private fun nav(label: String, glyph: Int, selected: Boolean, action: () -> Unit) = column().apply {
        gravity = Gravity.CENTER; minimumHeight = dp(56)
        background = interactive(if (selected) palette.surfaceAlt else palette.surface, CloudTokens.radiusButton)
        val tint = if (selected) palette.text else palette.muted
        addView(icon(glyph,tint)); addView(text(label,CloudTextStyle.CAPTION))
        isSelected = selected; isFocusable = true; contentDescription = label; setOnClickListener { action() }
    }
    fun floatingWheat(action: () -> Unit) = ImageView(ctx).apply {
        background = interactive(palette.surface, CloudTokens.wheatBubble, true)
        setImageResource(R.drawable.ic_wheat)
        setColorFilter(palette.primary)
        val pad = dp(12)
        setPadding(pad,pad,pad,pad)
        contentDescription = "CloudBot kontrol panelini aç; taşımak için sürükle"
        isFocusable = true
        setOnClickListener { action() }
    }
    fun wheatPanel(status: String, startLabel: String, canStart: Boolean, canPause: Boolean,
                   canStop: Boolean, start: () -> Unit, pause: () -> Unit, stop: () -> Unit,
                   collapse: () -> Unit, settings: () -> Unit, errors: () -> Unit,
                   close: () -> Unit, captureEnabled: Boolean, captureStatus: String?, capture: () -> Unit,
                   visionEnabled: Boolean, visionStatus: String?, vision: () -> Unit,
                   recognitionStatus: String?, recognize: () -> Unit,
                   ocrStatus: String?, ocr: () -> Unit,
                   sceneStatus: String?, scene: () -> Unit,
                   debugEnabled: Boolean, debugToggle: () -> Unit,
                   taskEnabled: Boolean, taskRunning: Boolean, taskStatus: String?, task: () -> Unit, manageTasks: () -> Unit, teachEnabled:Boolean=false, teach:()->Unit={}): View {
        val panel = card()
        val header = row()
        header.addView(icon(R.drawable.ic_wheat, palette.primary))
        header.addView(text("CloudBot", CloudTextStyle.SUBTITLE),
            LinearLayout.LayoutParams(0,-2,1f).apply { marginStart = dp(8) })
        header.addView(button("–", CloudKind.SECONDARY, CloudSize.SMALL, collapse).apply {
            contentDescription = "Paneli küçült"
        }, LinearLayout.LayoutParams(dp(52),-2))
        add(panel,header)
        add(panel,chip(status),CloudTokens.smallSpacing)
        fun control(label: String, kind: CloudKind, enabled: Boolean, action: () -> Unit) =
            button(label,kind,CloudSize.SMALL,action).apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else .45f
            }
        add(panel,control(startLabel,CloudKind.PRIMARY,canStart,start),CloudTokens.smallSpacing)
        val controls = row()
        controls.addView(control("Duraklat",CloudKind.SECONDARY,canPause,pause),
            LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(control("Durdur",CloudKind.DANGER,canStop,stop),
            LinearLayout.LayoutParams(0,-2,1f).apply { marginStart = dp(8) })
        add(panel,controls,CloudTokens.smallSpacing)
        add(panel,button("Görev yönetimi",CloudKind.SECONDARY,CloudSize.SMALL,manageTasks),CloudTokens.smallSpacing)
        add(panel,control("Öğretme modu (seçili görev)",CloudKind.SECONDARY,teachEnabled,teach),CloudTokens.smallSpacing)
        add(panel,control("Ekranı test et",CloudKind.SECONDARY,captureEnabled,capture),CloudTokens.smallSpacing)
        if (captureStatus != null) add(panel,text(captureStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,control("OpenCV testi",CloudKind.SECONDARY,visionEnabled,vision),CloudTokens.smallSpacing)
        if (visionStatus != null) add(panel,text(visionStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,control("Seçili görseli karşılaştır",CloudKind.SECONDARY,visionEnabled,recognize),CloudTokens.smallSpacing)
        if (recognitionStatus != null) add(panel,text(recognitionStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,control(if (debugEnabled) "Görsel hata ayıklama: Açık" else "Görsel hata ayıklama: Kapalı",
            CloudKind.SECONDARY,visionEnabled,debugToggle),CloudTokens.smallSpacing)
        add(panel,control("OCR sayaç testi",CloudKind.SECONDARY,visionEnabled,ocr),CloudTokens.smallSpacing)
        if (ocrStatus != null) add(panel,text(ocrStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,control("Nesneleri tara",CloudKind.SECONDARY,visionEnabled,scene),CloudTokens.smallSpacing)
        if (sceneStatus != null) add(panel,text(sceneStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,control(if (taskRunning) "Görevi durdur" else "Görev motorunu başlat",CloudKind.SECONDARY,taskEnabled || taskRunning,task),CloudTokens.smallSpacing)
        if (taskStatus != null) add(panel,text(taskStatus,CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
        add(panel,divider(),CloudTokens.smallSpacing)
        add(panel,setting("Ayarlar","",R.drawable.ic_settings,settings),0)
        add(panel,setting("Hata günlüğü","",R.drawable.ic_info,errors),0)
        add(panel,button("Paneli kapat",CloudKind.SECONDARY,CloudSize.SMALL,close),0)
        return ScrollView(ctx).apply { addView(panel); isFillViewport = true }
    }
    fun teachingPanel(message:String,ready:Boolean,next:()->Unit,collapse:()->Unit,cancel:()->Unit):View {
        val panel=card()
        add(panel,text("Öğretme modu",CloudTextStyle.SUBTITLE))
        add(panel,text(message))
        add(panel,button("Bu aşamayı kaydet",action=next).apply { isEnabled=ready })
        add(panel,button("Oyuna dön",CloudKind.SECONDARY,action=collapse))
        add(panel,button("İptal",CloudKind.DANGER,action=cancel))
        return ScrollView(ctx).apply { addView(panel) }
    }

    /** Annotate two tight rectangles on the frozen picker image, never on the live game. */
    internal fun teachingPreview(frame:com.bulut.cloudbot.vision.DebugSnapshot,harvest:Boolean,
        crops:List<com.bulut.cloudbot.vision.LearningLabel>,
        done:(com.bulut.cloudbot.automation.AgentBox?,com.bulut.cloudbot.automation.AgentBox?,com.bulut.cloudbot.vision.LearningLabel?,Boolean)->Unit):View {
        val root=column().apply { setBackgroundColor(palette.background) }
        val hint=text(if(harvest) "Önce orak simgesinin çevresini çiz." else "Dokunduğun veya sürüklemeye başladığın alanı çiz. Sürüklediysen hedefi de çiz.",CloudTextStyle.SUBTITLE)
        val boxes=mutableListOf<com.bulut.cloudbot.automation.AgentBox>()
        val area=android.graphics.RectF()
        val paint=android.graphics.Paint(3)
        val image=object:View(ctx) {
            var sx=0f;var sy=0f
            override fun onDraw(c:android.graphics.Canvas) {
                if(frame.bitmap.isRecycled) return
                val b=frame.bitmap
                val scale=minOf(width.toFloat()/b.width,height.toFloat()/b.height)
                val w=b.width*scale;val h=b.height*scale
                area.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                paint.style=android.graphics.Paint.Style.FILL
                c.drawBitmap(b,null,area,paint)
                boxes.forEachIndexed { i,q ->
                    paint.color=if(i==0) palette.primary else CloudTokens.learningMark
                    paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=dp(3).toFloat()
                    c.drawRect(area.left+q.x1*area.width()/1000,area.top+q.y1*area.height()/1000,
                        area.left+q.x2*area.width()/1000,area.top+q.y2*area.height()/1000,paint)
                }
            }
            override fun onTouchEvent(e:android.view.MotionEvent):Boolean {
                if(area.isEmpty || boxes.size>=2) return true
                when(e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { sx=e.x;sy=e.y;return area.contains(sx,sy) }
                    android.view.MotionEvent.ACTION_UP -> {
                        if(!area.contains(e.x,e.y)) return true
                        fun x(v:Float)=((v-area.left)*1000/area.width()).toInt()
                        fun y(v:Float)=((v-area.top)*1000/area.height()).toInt()
                        val q=com.bulut.cloudbot.automation.AgentBox(x(minOf(sx,e.x)),y(minOf(sy,e.y)),x(maxOf(sx,e.x)),y(maxOf(sy,e.y)))
                        if(q.valid() && q.x2-q.x1<=180 && q.y2-q.y1<=220) {
                            boxes.add(q);hint.text=if(harvest) {
                                if(boxes.size==1) "Şimdi hasat ettiğin tek olgun ekin tarlasını çiz." else "İki alan doğruysa başarılı hasadı onayla."
                            } else if(boxes.size==1) "Dokunma için onayla; sürükleme için hedef kutusunu çiz." else "İki alan doğruysa işlemi onayla."
                            invalidate()
                        } else hint.text="Küçük, geçerli bir nesne kutusu çiz."
                    }
                }
                return true
            }
        }
        add(root,hint)
        var selectedCrop=crops.firstOrNull()
        if(harvest) {
            val cropTitle=text("Ekin: "+(selectedCrop?.name ?: "Katalog bulunamadı"),CloudTextStyle.CAPTION)
            add(root,cropTitle)
            val list=android.widget.ListView(ctx).apply {
                adapter=object:android.widget.ArrayAdapter<String>(ctx,android.R.layout.simple_list_item_1,crops.map { it.name }) {
                    override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                        text(getItem(position).orEmpty()).apply { setBackgroundColor(palette.surfaceAlt);setPadding(dp(8),dp(4),dp(8),dp(4)) }
                }
                setOnItemClickListener { _,_,position,_ -> selectedCrop=crops[position];cropTitle.text="Ekin: "+crops[position].name }
            }
            root.addView(list,LinearLayout.LayoutParams(-1,dp(88)))
        }
        root.addView(image,LinearLayout.LayoutParams(-1,0,1f))
        val actions=row()
        actions.addView(button("Sıfırla",CloudKind.SECONDARY,action={boxes.clear();hint.text=if(harvest) "Orak simgesini çiz." else "İşlem başlangıç kutusunu çiz.";image.invalidate()}),LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button("İptal",CloudKind.DANGER,action={done(null,null,null,false)}),LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button(if(harvest) "Başarılı hasadı onayla" else "Görev sonucu tamamlandı",action={if(boxes.size==2 || (!harvest && boxes.size==1)) done(boxes[0],boxes.getOrNull(1),selectedCrop,true)}),LinearLayout.LayoutParams(0,-2,2f))
        add(root,actions)
        if(!harvest) add(root,button("Başarılı ara adım • görev devam ediyor",CloudKind.SECONDARY,action={
            if(boxes.isNotEmpty())done(boxes[0],boxes.getOrNull(1),null,false)
        }))
        return root
    }

    /** Frozen screenshot + magnified crop share the exact selected pixel bounds.
     * No gestures are forwarded to the underlying screen. */
    fun learningPreview(request: com.bulut.cloudbot.vision.LearningReview,
                        submit: (com.bulut.cloudbot.vision.LearningDecision?) -> Unit): View {
        val root=column().apply { setBackgroundColor(palette.background) }
        val frame=request.snapshot.bitmap
        var selection=request.region
        var editing=false
        var submitted=false
        val states=com.bulut.cloudbot.vision.LearningState.entries
        val choices=listOf(request.proposed)+request.choices.filter { it.id!=request.proposed.id }
        val status=text("Tahmin: "+request.proposed.name+" • "+request.state.title,CloudTextStyle.SUBTITLE)
        val instruction=text("Dondurulmuş ekran • Otomasyon durdu • "+request.reason,CloudTextStyle.CAPTION)
        val coordinates=text("",CloudTextStyle.CAPTION)
        val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val picture=android.graphics.RectF()
        val image=object: View(ctx) {
            private var startX=0f
            private var startY=0f
            private var dragging=false
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                if(frame.isRecycled || width<=0 || height<=0) return
                val scale=minOf(width.toFloat()/frame.width,height.toFloat()/frame.height)
                val w=frame.width*scale;val h=frame.height*scale
                picture.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                paint.style=android.graphics.Paint.Style.FILL
                canvas.drawBitmap(frame,null,picture,paint)
                val r=selection
                val bounds=android.graphics.RectF(picture.left+r.x*scale,picture.top+r.y*scale,
                    picture.left+(r.x+r.width)*scale,picture.top+(r.y+r.height)*scale)
                paint.color=CloudTokens.learningMark
                paint.style=android.graphics.Paint.Style.STROKE
                paint.strokeWidth=dp(2).toFloat()
                canvas.drawOval(bounds,paint)
                paint.style=android.graphics.Paint.Style.FILL
            }
            private fun px(x:Float)=((x-picture.left)/picture.width()*frame.width).coerceIn(0f,frame.width.toFloat())
            private fun py(y:Float)=((y-picture.top)/picture.height()*frame.height).coerceIn(0f,frame.height.toFloat())
            override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
                if(!editing || submitted || picture.isEmpty) return true
                when(event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        if(!picture.contains(event.x,event.y)) return true
                        startX=px(event.x);startY=py(event.y);dragging=true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_MOVE,android.view.MotionEvent.ACTION_UP -> {
                        if(!dragging) return true
                        val x=px(event.x);val y=py(event.y)
                        val l=kotlin.math.floor(minOf(startX,x)).toInt()
                        val t=kotlin.math.floor(minOf(startY,y)).toInt()
                        val r=kotlin.math.ceil(maxOf(startX,x)).toInt()
                        val b=kotlin.math.ceil(maxOf(startY,y)).toInt()
                        val candidate=com.bulut.cloudbot.vision.Region(l,t,r-l,b-t)
                        if(com.bulut.cloudbot.vision.validReferenceCrop(candidate,frame.width,frame.height)) {
                            selection=candidate
                            refreshLearning?.invoke()
                        }
                        if(event.actionMasked==android.view.MotionEvent.ACTION_UP) {
                            dragging=false;parent?.requestDisallowInterceptTouchEvent(false);performClick()
                        }
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> { dragging=false;parent?.requestDisallowInterceptTouchEvent(false) }
                }
                return true
            }
            private var refreshLearning:(()->Unit)?=null
            fun setRefresh(action:()->Unit) { refreshLearning=action }
            override fun performClick():Boolean { super.performClick(); return true }
        }.apply { contentDescription="Dondurulmuş oyun karesi; kırmızı çember seçili nesne";isClickable=true }
        val crop=object: View(ctx) {
            override fun onDraw(canvas:android.graphics.Canvas) {
                super.onDraw(canvas)
                if(frame.isRecycled || width<=0 || height<=0) return
                val r=selection
                if(!r.inside(frame.width,frame.height)) return
                val scale=minOf(width.toFloat()/r.width,height.toFloat()/r.height)
                val w=r.width*scale;val h=r.height*scale
                paint.style=android.graphics.Paint.Style.FILL
                canvas.drawBitmap(frame,android.graphics.Rect(r.x,r.y,r.x+r.width,r.y+r.height),
                    android.graphics.RectF((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2),paint)
            }
        }.apply { contentDescription="Seçilen nesnenin yakın plan görüntüsü" }
        fun refresh() {
            coordinates.text="Seçim: ${selection.width} × ${selection.height} px"
            image.invalidate();crop.invalidate()
        }
        image.setRefresh { refresh() }
        val details=column()
        val editPanel=column().apply { visibility=View.GONE }
        var selectedLabel=0
        var selectedState=states.indexOf(request.state)
        val selectedText=text("Nesne: "+choices[selectedLabel].name,CloudTextStyle.CAPTION)
        val stateText=text("Durum: "+states[selectedState].title,CloudTextStyle.CAPTION)
        // Inline lists avoid a focus-taking popup or keyboard over the game.
        fun picker(values:List<String>,onPick:(Int)->Unit)=android.widget.ListView(ctx).apply {
            adapter=object:android.widget.ArrayAdapter<String>(ctx,android.R.layout.simple_list_item_1,values) {
                override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    text(getItem(position).orEmpty()).apply {
                        setBackgroundColor(palette.surfaceAlt);setPadding(dp(10),dp(8),dp(10),dp(8))
                    }
            }
            setOnItemClickListener { _,_,position,_ -> onPick(position) }
            setOnTouchListener { v,event ->
                v.parent?.requestDisallowInterceptTouchEvent(event.actionMasked!=android.view.MotionEvent.ACTION_UP &&
                    event.actionMasked!=android.view.MotionEvent.ACTION_CANCEL)
                false
            }
        }
        val labels=picker(choices.map { it.name+" • "+it.id }) {
            selectedLabel=it;selectedText.text="Nesne: "+choices[it].name
        }
        val stateList=picker(states.map { it.title }) {
            selectedState=it;stateText.text="Durum: "+states[it].title
        }
        fun finish(decision:com.bulut.cloudbot.vision.LearningDecision?) {
            if(submitted) return
            submitted=true
            submit(decision)
        }
        add(details,status,0);add(details,instruction,0)
        details.addView(crop,LinearLayout.LayoutParams(-1,dp(100)))
        add(details,coordinates,0)
        val actions=row()
        val accept=button("Doğru",CloudKind.PRIMARY,CloudSize.SMALL) {
            finish(com.bulut.cloudbot.vision.LearningDecision(request.region,request.proposed,request.state,false))
        }
        actions.addView(accept,LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button("Düzelt",CloudKind.SECONDARY,CloudSize.SMALL) {
            editing=true;editPanel.visibility=View.VISIBLE;accept.isEnabled=false
            instruction.text="Doğru nesneyi çerçevelemek için ekranda sürükle; tür ve durumu seç."
        },LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button("Reddet",CloudKind.DANGER,CloudSize.SMALL) {
            finish(com.bulut.cloudbot.vision.LearningDecision(request.region,request.proposed,request.state,true))
        },LinearLayout.LayoutParams(0,-2,1f))
        add(details,actions,0)
        add(editPanel,selectedText)
        editPanel.addView(labels,LinearLayout.LayoutParams(-1,dp(136)))
        add(editPanel,stateText)
        editPanel.addView(stateList,LinearLayout.LayoutParams(-1,dp(100)))
        add(editPanel,button("Düzeltmeyi kaydet",CloudKind.PRIMARY,CloudSize.SMALL) {
            finish(com.bulut.cloudbot.vision.LearningDecision(selection,
                choices[selectedLabel],states[selectedState],false))
        })
        add(details,editPanel,0)
        add(details,button("Kaydetmeden durdur",CloudKind.SECONDARY,CloudSize.SMALL) { finish(null) },0)
        val scroll=ScrollView(ctx).apply { addView(details);isFillViewport=true }
        // Landscape: large frozen scene on left, controls and magnified crop on right.
        val landscape=ctx.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if(landscape) {
            val content=row().apply { gravity=Gravity.TOP }
            content.addView(image,LinearLayout.LayoutParams(0,-1,1.5f))
            content.addView(scroll,LinearLayout.LayoutParams(0,-1,1f))
            root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        } else {
            root.addView(image,LinearLayout.LayoutParams(-1,0,1f))
            root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        }
        refresh()
        return root
    }

    /** Inspect a frozen capture, never draw on the mutable live game scene. */
    fun visionPreview(snapshot: com.bulut.cloudbot.vision.DebugSnapshot, close: () -> Unit): View {
        val root = column().apply { setBackgroundColor(palette.background) }
        val header = row()
        header.addView(text("Görsel hata ayıklama • Dondurulmuş kare",CloudTextStyle.CAPTION),
            LinearLayout.LayoutParams(0,-2,1f))
        header.addView(button("Kapat",CloudKind.SECONDARY,CloudSize.SMALL,close))
        root.addView(header)
        val canvasView = object : View(ctx) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                if (snapshot.bitmap.isRecycled || width <= 0 || height <= 0) return
                val factor = minOf(width.toFloat()/snapshot.sourceWidth,height.toFloat()/snapshot.sourceHeight)
                val left = (width-snapshot.sourceWidth*factor)/2f
                val top = (height-snapshot.sourceHeight*factor)/2f
                val picture = android.graphics.RectF(left,top,left+snapshot.sourceWidth*factor,top+snapshot.sourceHeight*factor)
                paint.style=android.graphics.Paint.Style.FILL
                paint.color=palette.text
                canvas.drawBitmap(snapshot.bitmap,null,picture,paint)
                paint.textSize=dp(11).toFloat()
                paint.typeface=Typeface.DEFAULT_BOLD
                fun mark(r: com.bulut.cloudbot.vision.Region, label: String, color: Int) {
                    val x=left+r.x*factor
                    val y=top+r.y*factor
                    val right=x+r.width*factor
                    val bottom=y+r.height*factor
                    paint.color=color
                    paint.style=android.graphics.Paint.Style.STROKE
                    paint.strokeWidth=dp(1).coerceAtLeast(1).toFloat()
                    canvas.drawRect(x,y,right,bottom,paint)
                    paint.style=android.graphics.Paint.Style.FILL
                    if (label.isEmpty()) return
                    val maxTextWidth=picture.width()-dp(4)
                    val clipped=label.take(paint.breakText(label,true,maxTextWidth.coerceAtLeast(0f),null))
                    val labelW=paint.measureText(clipped)+dp(4)
                    val textX=x.coerceIn(picture.left,(picture.right-labelW).coerceAtLeast(picture.left))
                    val baseline=(y-2f).coerceIn(picture.top+paint.textSize,(picture.bottom-2f).coerceAtLeast(picture.top+paint.textSize))
                    paint.color=palette.background
                    canvas.drawRect(textX,baseline-paint.textSize,textX+labelW,baseline+2f,paint)
                    paint.color=color
                    canvas.drawText(clipped,textX+2f,baseline,paint)
                }
                snapshot.objects.forEach { obj ->
                    val evidence=when(obj.evidence) {
                        com.bulut.cloudbot.vision.ObjectEvidence.FIELD_PATTERN -> "şekil"
                        com.bulut.cloudbot.vision.ObjectEvidence.CATALOG_LABEL -> "OCR etiketi"
                        com.bulut.cloudbot.vision.ObjectEvidence.LOCAL_REFERENCE -> "referans"
                        com.bulut.cloudbot.vision.ObjectEvidence.RF_DETR_CANDIDATE -> "RF-DETR adayı"
                    }
                    val color=when(obj.evidence) {
                        com.bulut.cloudbot.vision.ObjectEvidence.FIELD_PATTERN -> palette.primary
                        com.bulut.cloudbot.vision.ObjectEvidence.CATALOG_LABEL -> palette.muted
                        com.bulut.cloudbot.vision.ObjectEvidence.LOCAL_REFERENCE -> palette.text
                        com.bulut.cloudbot.vision.ObjectEvidence.RF_DETR_CANDIDATE -> palette.primary
                    }
                    mark(obj.bounds,"${obj.label} • ${(obj.confidence*100).toInt()}/100 • $evidence",color)
                }
                snapshot.rois.forEach { (kind,r) ->
                    val raw=snapshot.rawCounters.firstOrNull { it.kind==kind }
                    val confirmed=snapshot.confirmedCounters.firstOrNull { it.kind==kind }
                    mark(r,kind.title+" • "+(raw?.value?.toString() ?: "?")+
                        (if (confirmed != null) " • doğrulandı: "+confirmed.value else " • okunamadı/doğrulanmadı"),
                        if (confirmed != null) palette.primary else palette.muted)
                    raw?.let { mark(it.bounds,"",palette.text) }
                }
            }
        }
        canvasView.contentDescription="Dondurulmuş oyun karesi üzerindeki nesne ve OCR okuma kutuları"
        root.addView(canvasView,LinearLayout.LayoutParams(-1,0,1f))
        if (snapshot.objects.isNotEmpty()) add(root,text("Kutular adaydır; renk, şekil veya OCR etiketi kesin kimlik değildir.",CloudTextStyle.CAPTION),0)
        return root
    }

    data class Shell(val root: LinearLayout, val body: LinearLayout)
    fun shell(isSettings: Boolean, home: () -> Unit, settings: () -> Unit): Shell {
        val root = column().apply { setBackgroundColor(palette.background) }
        val header = row().apply {
            setPadding(dp(20),dp(12),dp(20),dp(12))
            addView(ImageView(ctx).apply { setImageResource(R.drawable.cloudbot_logo); contentDescription = null },
                LinearLayout.LayoutParams(dp(40),dp(40)))
            addView(text("CloudBot", CloudTextStyle.TITLE), LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(12) })
        }
        root.addView(header)
        val body = column().apply { val p=dp(CloudTokens.screenPadding);setPadding(p,dp(8),p,p) }
        val scroll = ScrollView(ctx).apply { isFillViewport = true }
        val centered = FrameLayout(ctx)
        val contentWidth = dp(minOf(CloudTokens.maxContentWidth, ctx.resources.configuration.screenWidthDp.coerceAtLeast(1)))
        centered.addView(body,FrameLayout.LayoutParams(contentWidth,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        scroll.addView(centered,FrameLayout.LayoutParams(-1,-2))
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val bar = row().apply {
            setBackgroundColor(palette.surface); setPadding(dp(12),dp(6),dp(12),dp(6))
            addView(nav("Yüzen panel",R.drawable.ic_home,!isSettings,home),LinearLayout.LayoutParams(0,-2,1f))
            addView(nav("Ayarlar",R.drawable.ic_settings,isSettings,settings),LinearLayout.LayoutParams(0,-2,1f))
        }
        root.addView(bar)
        return Shell(root,body)
    }
    @Suppress("DEPRECATION")
    fun attach(activity: Activity, shell: Shell) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // The Activity decor may not have a ViewRoot yet during onCreate.
            // Use the attached content view's controller, never PhoneWindow's early getter.
            shell.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeOnAttachStateChangeListener(this)
                    view.post {
                        if (Build.VERSION.SDK_INT >= 30 && view.isAttachedToWindow && !activity.isDestroyed) {
                            try {
                                view.windowInsetsController?.setSystemBarsAppearance(if (dark) 0 else mask,mask)
                            } catch (_: NullPointerException) {
                                // An OEM may still delay its controller; keep platform theme colors.
                                android.util.Log.w("CloudBot","System bar controller not ready")
                            }
                            view.requestApplyInsets()
                        }
                    }
                }
                override fun onViewDetachedFromWindow(view: View) = Unit
            })
            shell.root.setOnApplyWindowInsetsListener { v, i ->
                val bars = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = i.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom)); i
            }
        } else {
            window.statusBarColor = palette.background; window.navigationBarColor = palette.background
            window.decorView.systemUiVisibility = if (dark) 0 else
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
        activity.setContentView(shell.root); shell.root.requestApplyInsets()
    }
    /** Minimal recovery UI intentionally avoids custom icons and drawable factories. */
    fun recoveryScreen(activity: Activity,report: String,copy: () -> Unit,retry: () -> Unit) {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            setPadding(dp(20),dp(20),dp(20),dp(20))
        }
        fun plainText(message: String, size: Float) = TextView(activity).apply {
            text = message
            textSize = size
            setTextColor(palette.text)
            setPadding(0,dp(8),0,dp(8))
        }
        content.addView(plainText("CloudBot — Kurtarma",24f))
        content.addView(plainText("Önceki açılışta hata kaydedildi. Panel otomatik başlatılmadı. Hata kaydını kopyalayıp paylaşabilirsin.",15f))
        content.addView(Button(activity).apply { text = "Hata kaydını kopyala"; setOnClickListener { copy() } })
        content.addView(Button(activity).apply { text = "Normal ekrana dön"; setOnClickListener { retry() } })
        content.addView(plainText(report,13f).apply { setTextIsSelectable(true) })
        val scroll = ScrollView(activity).apply { addView(content); isFillViewport = true }
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v,i ->
                val bars = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom)
                i
            }
        }
        activity.setContentView(scroll)
        scroll.requestApplyInsets()
    }

    fun updateCredentialDialog(onSave: (String,Boolean) -> Unit) {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = card()
        add(panel,text("GitHub erişimi",CloudTextStyle.SUBTITLE))
        add(panel,text("Yalnız Cloudbot deposu için Contents: Read erişimine sahip fine-grained token. Anahtarı sohbet veya günlükte paylaşma. Yalnız oturum seçilirse uygulama kapanınca veya güncellenince tekrar girmen gerekir; şifreli hatırlama isteğe bağlıdır.",CloudTextStyle.CAPTION))
        val field = input("GitHub okuma anahtarı").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        add(panel,field)
        add(panel,button("Yalnız bu oturumda kullan",CloudKind.SECONDARY) {
            val value = field.text.toString()
            field.text.clear()
            d.dismiss()
            onSave(value,false)
        })
        add(panel,button("Bu cihazda şifreli hatırla",CloudKind.SECONDARY) {
            val value = field.text.toString()
            field.text.clear()
            d.dismiss()
            onSave(value,true)
        })
        add(panel,button("İptal",CloudKind.SECONDARY) { field.text.clear(); d.dismiss() })
        d.setContentView(ScrollView(ctx).apply { addView(panel) })
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        d.window?.setLayout(dp(minOf(420,(ctx.resources.configuration.screenWidthDp-32).coerceAtLeast(1))),-2)
    }

    /** The preview is borrowed until the dialog closes; only normalized selection coordinates escape. */
    fun cropDialog(preview: com.bulut.cloudbot.vision.ReferencePreview,
                   onCrop: (com.bulut.cloudbot.vision.Region) -> Unit,
                   onClose: () -> Unit): Dialog {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = card()
        add(panel,text("Görsel bölgesini seç",CloudTextStyle.SUBTITLE))
        add(panel,text("Nesnenin etrafına sürükleyerek bir dikdörtgen çiz. Yalnız seçtiğin bölge kaydedilir.",CloudTextStyle.CAPTION))
        var selection = com.bulut.cloudbot.vision.Region(0,0,preview.sourceWidth,preview.sourceHeight)
        val info = text("",CloudTextStyle.CAPTION)
        val save = button("Seçili bölgeyi kaydet",CloudKind.PRIMARY) {
            val chosen = selection
            if (com.bulut.cloudbot.vision.validReferenceCrop(chosen,preview.sourceWidth,preview.sourceHeight)) {
                d.dismiss()
                onCrop(chosen)
            }
        }
        fun refresh() {
            val valid = com.bulut.cloudbot.vision.validReferenceCrop(selection,preview.sourceWidth,preview.sourceHeight)
            info.text = "${selection.width} × ${selection.height} piksel" + if (valid) "" else " • Daha küçük/geçerli bölge seç"
            save.isEnabled = valid
        }
        val image = object : View(ctx) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            private val imageBounds = android.graphics.RectF()
            private var startX = 0f
            private var startY = 0f
            private var dragging = false
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                if (preview.bitmap.isRecycled || width == 0 || height == 0) return
                val scale = minOf(width.toFloat()/preview.bitmap.width,height.toFloat()/preview.bitmap.height)
                val w = preview.bitmap.width*scale
                val h = preview.bitmap.height*scale
                imageBounds.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                paint.style = android.graphics.Paint.Style.FILL
                canvas.drawBitmap(preview.bitmap,null,imageBounds,paint)
                paint.color = palette.primary
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = dp(2).toFloat()
                val fx = imageBounds.width()/preview.sourceWidth
                val fy = imageBounds.height()/preview.sourceHeight
                canvas.drawRect(imageBounds.left+selection.x*fx,imageBounds.top+selection.y*fy,
                    imageBounds.left+(selection.x+selection.width)*fx,
                    imageBounds.top+(selection.y+selection.height)*fy,paint)
                paint.style = android.graphics.Paint.Style.FILL
            }
            private fun px(x: Float) = ((x-imageBounds.left)/imageBounds.width()*preview.sourceWidth)
                .coerceIn(0f,preview.sourceWidth.toFloat())
            private fun py(y: Float) = ((y-imageBounds.top)/imageBounds.height()*preview.sourceHeight)
                .coerceIn(0f,preview.sourceHeight.toFloat())
            override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
                if (imageBounds.isEmpty) return false
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        if (!imageBounds.contains(event.x,event.y)) return false
                        startX = px(event.x); startY = py(event.y); dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_MOVE,android.view.MotionEvent.ACTION_UP -> {
                        if (!dragging) return false
                        val x = px(event.x); val y = py(event.y)
                        val left = kotlin.math.floor(minOf(startX,x)).toInt()
                        val top = kotlin.math.floor(minOf(startY,y)).toInt()
                        val right = kotlin.math.ceil(maxOf(startX,x)).toInt()
                        val bottom = kotlin.math.ceil(maxOf(startY,y)).toInt()
                        selection = com.bulut.cloudbot.vision.Region(left,top,right-left,bottom-top)
                        refresh(); invalidate()
                        if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                            dragging = false; parent?.requestDisallowInterceptTouchEvent(false); performClick()
                        }
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        dragging = false; parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                return true
            }
            override fun performClick(): Boolean { super.performClick(); return true }
        }.apply { contentDescription = "Ekran görüntüsü; kırpmak için sürükle"; isClickable = true }
        panel.addView(image,LinearLayout.LayoutParams(-1,dp(230)))
        add(panel,info)
        add(panel,save)
        add(panel,button("İptal",CloudKind.SECONDARY) { d.dismiss() })
        refresh()
        d.setContentView(ScrollView(ctx).apply { addView(panel) })
        d.setOnDismissListener { onClose() }
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        d.window?.setLayout(dp(minOf(480,(ctx.resources.configuration.screenWidthDp-24).coerceAtLeast(1))),-2)
        return d
    }

    fun inventoryDialog(title: String, current: Int?, onSave: (Int) -> Unit, onForget: () -> Unit) {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = card()
        add(panel,text(title,CloudTextStyle.SUBTITLE))
        add(panel,text("Oyunda gördüğün adedi gir. 0 gerçek sıfırdır; bilinmeyen için Kaydı unut seç.",CloudTextStyle.CAPTION))
        val field = input("Adet").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            current?.let { setText(it.toString()) }
        }
        add(panel,field)
        val status = text("",CloudTextStyle.CAPTION)
        add(panel,status)
        add(panel,button("Kaydet",CloudKind.PRIMARY) {
            val value = field.text.toString().toIntOrNull()
            if (value == null || value !in 0..1_000_000) status.text = "0–1.000.000 arasında adet gir."
            else { d.dismiss(); onSave(value) }
        })
        add(panel,button("Kaydı unut",CloudKind.SECONDARY) { d.dismiss(); onForget() })
        add(panel,button("İptal",CloudKind.SECONDARY) { d.dismiss() })
        d.setContentView(ScrollView(ctx).apply { addView(panel) })
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        d.window?.setLayout(dp(minOf(420,(ctx.resources.configuration.screenWidthDp-32).coerceAtLeast(1))),-2)
    }

    fun dialog(title: String, details: String, options: List<Pair<String, () -> Unit>>) {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = card()
        add(panel,text(title,CloudTextStyle.SUBTITLE)); add(panel,text(details))
        options.forEach { (label, action) -> add(panel,button(label,CloudKind.SECONDARY) { d.dismiss(); action() }) }
        add(panel,button("Kapat",CloudKind.SECONDARY) { d.dismiss() })
        val scroller = ScrollView(ctx).apply { addView(panel) }
        d.setContentView(scroller); d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        d.window?.setLayout(dp(minOf(420,(ctx.resources.configuration.screenWidthDp-32).coerceAtLeast(1))),-2)
    }
}



