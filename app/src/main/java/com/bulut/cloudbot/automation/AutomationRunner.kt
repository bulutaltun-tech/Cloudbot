package com.bulut.cloudbot.automation

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.access.CloudAccessService
import com.bulut.cloudbot.access.GestureSpec
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.vision.VisualReference

/** Foreground-only, explicitly started, finite observe/decide/act/verify loop. */
class AutomationRunner(
    private val app: CloudBotApplication,
    private val canTap: (Float,Float) -> Boolean,
    private val changed: (String) -> Unit
) {
    companion object { const val GAME_PACKAGE = "com.supercell.hayday" }
    private val main = Handler(Looper.getMainLooper())
    private val knowledge = AutomationKnowledge(app)
    private val decision = DecisionEngine()
    private var generation = 0L
    private var actions = 0
    private var scanInFlight = false
    var running = false
        private set
    private var rules = emptyList<VisualRule>()
    private var refs = emptyList<VisualReference>()

    fun start() {
        if (running) return
        if (scanInFlight) { changed("Önceki görüntü analizi tamamlanıyor; tekrar dene."); return }
        if (CloudAccessService.targetPackage != GAME_PACKAGE || CloudAccessService.activePackage() != GAME_PACKAGE) {
            changed("Görev için Hay Day ekranında dokunma oturumu başlat."); return
        }
        try {
            rules = knowledge.rules()
            if (rules.isEmpty()) { changed("Görsel kütüphaneden başlangıç ve sonuç kuralı ekle."); return }
            refs = rules.flatMap { listOf(it.trigger,it.outcome) }.distinct().map {
                knowledge.reference(it) ?: error("Missing reference")
            }
            running = true
            actions = 0
            val token = ++generation
            changed("Görev gözlem yapıyor…")
            main.postDelayed({ if (live(token)) cycle(token) },RecoveryPolicy.SETTLE_MS)
        } catch (e: Exception) {
            app.errors.record(ErrorCode.DECISION_FAILED,e); if (running) stop("Kural okunamadı; referansları kontrol et.") else changed("Kural okunamadı; referansları kontrol et.")
        }
    }

    fun stop(message: String = "Görev durduruldu.") {
        if (!running) return
        running = false
        generation++
        changed(message)
    }

    private fun live(token: Long): Boolean {
        if (!running || token != generation) return false
        if (CloudAccessService.targetPackage != GAME_PACKAGE ||
            CloudAccessService.activePackage() != GAME_PACKAGE) {
            stop("Hedef ekran değişti; görev durdu."); return false
        }
        return true
    }

    private fun scan(token: Long, done: (ScreenState) -> Unit) {
        if (!live(token)) return
        if (scanInFlight) { stop("Görüntü motoru meşgul."); return }
        scanInFlight = true
        val selected = refs.toList()
        var settled = false
        val timeout = Runnable {
            if (!settled && live(token)) stop("Görüntü analizi zaman aşımı; görev durdu.")
        }
        main.postDelayed(timeout,RecoveryPolicy.BATCH_TIMEOUT_MS)
        app.visualReferences.worker.execute {
            val images = linkedMapOf<String,Bitmap>()
            var loaded = false
            try {
                selected.forEach { images[it.id] = app.visualReferences.load(it) }
                loaded = true
            } catch (e: Exception) { app.errors.record(ErrorCode.REFERENCE_FAILED,e) }
            catch (e: OutOfMemoryError) { app.errors.record(ErrorCode.REFERENCE_FAILED,e) }
            main.post {
                if (!loaded || !live(token)) {
                    images.values.forEach { it.recycle() }
                    scanInFlight = false
                    settled = true; main.removeCallbacks(timeout)
                    if (live(token)) stop("Görsel okunamadı; görev durdu.")
                } else {
                    CloudAccessService.analyzeBatch(GAME_PACKAGE,images) { matches,at ->
                        images.values.forEach { if (!it.isRecycled) it.recycle() }
                        scanInFlight = false
                        if (!settled) {
                            settled = true; main.removeCallbacks(timeout)
                            if (live(token)) {
                                if (matches == null || matches.keys != images.keys ||
                                    !RecoveryPolicy.fresh(SystemClock.elapsedRealtime(),at)) {
                                    stop("Görüntü belirsiz veya eski; işlem yapılmadı.")
                                } else done(ScreenState(matches,at))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun cycle(token: Long) {
        if (!live(token)) return
        if (actions >= RecoveryPolicy.MAX_ACTIONS) { stop("Oturum işlem sınırına ulaştı."); return }
        scan(token, before@{ screen ->
            val rule = try {
                if (knowledge.rules() != rules) { stop("Kurallar değişti; görev durdu."); return@before }
                decision.choose(rules,screen,knowledge::experience)
            } catch (e: Exception) {
                app.errors.record(ErrorCode.DECISION_FAILED,e); stop("Karar verilemedi."); return@before
            }
            if (rule == null) { stop("Güvenli bir sonraki adım bulunamadı."); return@before }
            main.postDelayed({
                if (live(token)) scan(token, confirmed@{ second ->
                    val match=decision.stableTrigger(rule,screen,second)
                    if (match == null || !RecoveryPolicy.fresh(SystemClock.elapsedRealtime(),second.capturedAt)) {
                        stop("İkinci karede hedef doğrulanmadı; dokunulmadı.")
                        return@confirmed
                    }
                    try {
                        if (knowledge.rules() != rules) { stop("Kurallar değişti; görev durdu."); return@confirmed }
                    } catch (e: Exception) {
                        app.errors.record(ErrorCode.DECISION_FAILED,e)
                        stop("Kurallar doğrulanamadı; görev durdu."); return@confirmed
                    }
                    execute(token,rule,second,match)
                })
            },650L)
        })
    }

    private fun execute(token: Long,rule: VisualRule,screen: ScreenState,match: com.bulut.cloudbot.vision.VisionMatch) {
            if (!live(token) || !RecoveryPolicy.fresh(SystemClock.elapsedRealtime(),screen.capturedAt) ||
                !canTap(match.screenX,match.screenY)) {
                stop("Dokunma hedefi güvenli değil; görev durdu."); return
            }
            actions++
            var answered = false
            val timeout = Runnable {
                if (!answered && live(token)) stop("Dokunma yanıtı alınamadı; tekrar edilmedi.")
            }
            main.postDelayed(timeout,3000L)
            val accepted = CloudAccessService.dispatch(GestureSpec.tap(match.screenX,match.screenY),GAME_PACKAGE) { ok ->
                if (answered) return@dispatch
                answered = true; main.removeCallbacks(timeout)
                if (!live(token)) return@dispatch
                if (!ok) {
                    knowledge.record(rule.id,false); stop("Dokunma tamamlanmadı; tekrar edilmedi.")
                } else {
                    main.postDelayed({
                        if (live(token)) scan(token) { after ->
                            val verified = decision.verified(rule,after)
                            knowledge.record(rule.id,verified)
                            if (!verified) stop("İşlem sonucu doğrulanamadı; tekrar edilmedi.")
                            else {
                                changed("Doğrulanan işlem: " + actions)
                                main.postDelayed({ if (live(token)) cycle(token) },RecoveryPolicy.CYCLE_DELAY_MS)
                            }
                        }
                    },RecoveryPolicy.SETTLE_MS)
                }
            }
            if (!accepted) {
                answered = true; main.removeCallbacks(timeout)
                knowledge.record(rule.id,false); stop("Dokunma reddedildi; tekrar edilmedi.")
            }
    }
}
