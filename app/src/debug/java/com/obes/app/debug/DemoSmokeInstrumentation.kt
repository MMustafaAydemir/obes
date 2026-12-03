package com.obes.app.debug

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.obes.app.MainActivity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** USB smoke test. Uses the real Compose accessibility tree and only the OBES window. */
class DemoSmokeInstrumentation : Instrumentation() {
    private lateinit var activity: Activity
    private lateinit var automation: UiAutomation
    private var nativeLogin = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        nativeLogin = arguments?.getString("flow") == "native-login"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val status = try {
            automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val report = if (nativeLogin) {
                exerciseNativeLogin()
                "Native giriş ekranı, parola kontrolü, varsayılan kapalı onay, canlı güvenlik görseli ve WebView ile Demo seçenekleri doğrulandı."
            } else {
                exerciseDemo()
                "OBES Demo E2E: Özet, Notlar, Program, Devamsızlık, Ayarlar; AGNO değişimi/sıfırlama ve AMOLED doğrulandı."
            }
            result.putString("stream", "$report\n")
            Activity.RESULT_OK
        } catch (failure: Exception) {
            result.putString("stream", "OBES cihaz testi başarısız: ${failure.message}\n")
            Activity.RESULT_CANCELED
        }
        finish(status, result)
    }

    private fun exerciseNativeLogin() {
        await { find("Parola") ?: find("Ayarlar sekmesi") }
        val openedFromSettings = find("Ayarlar sekmesi") != null
        if (openedFromSettings) {
            click("Ayarlar sekmesi")
            click(scrollTo("Giriş ekranını aç"), "Giriş ekranını aç")
        }
        await("kullanıcı adı alanı") { find("Öğrenci numarası / Kullanıcı adı") }
        await("otomatik yüklenen OBS güvenlik görseli", timeoutMs = 15_000) { find("OBS güvenlik görseli") }
        click("Parolayı göster")
        click("Parolayı gizle")
        val consent = scrollTo("Giriş bilgilerimi şifreli sakla")
        check(consent.isCheckable && !consent.isChecked) { "Kimlik kasası varsayılan olarak kapalı görünmedi." }
        click(scrollTo("Güvenlik görselini yenile", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD), "Güvenlik görselini yenile")
        await("OBS güvenlik görseli", timeoutMs = 15_000) { find("OBS güvenlik görseli") }
        scrollTo("Görseldeki güvenlik kodu")
        scrollTo("Tarayıcı / e-Devlet ile Giriş (WebView)")
        scrollTo("Demo Modu ile İncele")
        if (openedFromSettings) click(scrollTo("Kayıtlı verilere dön"), "Kayıtlı verilere dön")
    }

    private fun exerciseDemo() {
        val entry = await { find("Demo Modu ile İncele") ?: find("Demo Modu") }
        if (entry.text?.toString() == "Demo Modu ile İncele" ||
            entry.contentDescription?.toString() == "Demo Modu ile İncele") {
            click(entry)
        } else {
            click("Ayarlar sekmesi")
            click("Demo Modunu Kapat")
            click("Demo Modu ile İncele")
        }
        await("Özet kartı") { find("Genel ortalama") }
        capture("overview")

        click("Notlar sekmesi")
        click("AGNO Simülatörü")
        val original = projectedGrade()
        capture("grades")
        trace("Simülatör açıldı $original")
        scrollTo("DEMO101 harf notu seç")
        click("DEMO101 harf notu seç")
        click("AA")
        trace("DEMO101 için AA seçildi")
        scrollTo("Sıfırla", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        val updated = await("AGNO tahmin değişimi ($original)") { projectedValue()?.takeIf { it != original } }
        check(updated != original) { "Simülasyon AGNO değerini güncellemedi." }
        click("Sıfırla")
        await("AGNO sıfırlama") { projectedValue()?.takeIf { it == original } }
        trace("AGNO değişimi ve sıfırlama doğrulandı $updated")

        click("Program sekmesi")
        click("Pazartesi")
        await("Program dersliği") { findPrefix("Derslik") }
        capture("schedule")

        click("Devamsızlık sekmesi")
        await("Devamsızlık dersi") { find("Matematik Temelleri") }
        capture("attendance")

        click("Ayarlar sekmesi")
        await("Ayarlar görünümü") { find("Görünüm") }
        val currentTheme = await("yerel tema tercihi") { activeTheme() }
        click("Tema seç")
        click("Açık")
        await("Açık tema") { activeTheme()?.takeIf { it == "Açık" } }
        capture("settings")
        click("Tema seç")
        click("AMOLED Saf Siyah")
        await("AMOLED tema") { activeTheme()?.takeIf { it == "AMOLED Saf Siyah" } }
        val blackShare = capture("amoled")
        check(blackShare > 0.25) { "AMOLED ekranında saf siyah arka plan doğrulanamadı." }
        click("Tema seç")
        click(currentTheme)
    }

    private fun activeTheme(): String? {
        val file = File(targetContext.noBackupFilesDir, "local-preferences.json")
        if (!file.exists()) return null
        return when (JSONObject(file.readText()).optString("theme", "SYSTEM")) {
            "SYSTEM" -> "Sistem"
            "LIGHT" -> "Açık"
            "DARK" -> "Koyu"
            "AMOLED" -> "AMOLED Saf Siyah"
            else -> null
        }
    }

    private fun projectedValue(): String? = appNodes().mapNotNull { it.contentDescription?.toString() }
        .firstOrNull { it.startsWith("Simüle AGNO ") }

    private fun projectedGrade(): String = await("Simüle AGNO metriği") { projectedValue() }

    private fun click(label: String) {
        val node = await(label) { find(label) }
        click(node, label)
    }

    private fun click(node: AccessibilityNodeInfo, label: String = "Demo girişi") {
        var target: AccessibilityNodeInfo? = node
        while (target != null && target.packageName?.toString() == targetContext.packageName) {
            if (target.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } &&
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        val root = automation.rootInActiveWindow
        val bounds = Rect().also(node::getBoundsInScreen)
        val window = Rect().also { root?.getBoundsInScreen(it) }
        check(root?.packageName?.toString() == targetContext.packageName &&
            node.packageName?.toString() == targetContext.packageName &&
            !bounds.isEmpty && window.contains(bounds.centerX(), bounds.centerY())) {
            "OBES kontrolü tıklanamadı ($label)."
        }
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            sendTouch(time, action, bounds.exactCenterX(), bounds.exactCenterY(), label)
        }
    }

    private fun scrollTo(label: String, direction: Int = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD): AccessibilityNodeInfo {
        repeat(8) {
            find(label)?.let { return it }
            val alternative = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            val scrolled = appNodes().any { node ->
                node.actionList.any { (it.id == direction || it.id == alternative) && node.performAction(it.id) }
            }
            if (!scrolled) swipe(direction, label)
            SystemClock.sleep(340)
        }
        return await(label) { find(label) }
    }

    private fun swipe(direction: Int, label: String) {
        val root = await("OBES kaydırma alanı ($label)") {
            automation.rootInActiveWindow?.takeIf { it.packageName?.toString() == targetContext.packageName }
        }
        val bounds = Rect().also(root::getBoundsInScreen)
        val x = bounds.exactCenterX()
        val upper = bounds.top + bounds.height() * 0.40f
        val lower = bounds.top + bounds.height() * 0.72f
        val forward = direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val start = if (forward) lower else upper
        val end = if (forward) upper else lower
        val time = SystemClock.uptimeMillis()
        sendTouch(time, MotionEvent.ACTION_DOWN, x, start, label)
        for (index in 1..8) {
            SystemClock.sleep(20)
            sendTouch(time, MotionEvent.ACTION_MOVE, x, start + (end - start) * index / 8, label)
        }
        sendTouch(time, MotionEvent.ACTION_UP, x, end, label)
    }

    private fun sendTouch(start: Long, action: Int, x: Float, y: Float, label: String) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(event, true)) { "OBES dokunması gönderilemedi ($label)." }
        } finally {
            event.recycle()
        }
    }

    private fun trace(label: String) {
        sendStatus(0, Bundle().apply { putString("stream", "$label\n") })
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        val nodes = appNodes().toList()
        return nodes.firstOrNull { it.contentDescription?.toString() == label }
            ?: nodes.firstOrNull { it.text?.toString() == label }
    }

    private fun findPrefix(prefix: String): AccessibilityNodeInfo? =
        appNodes().firstOrNull {
            it.contentDescription?.toString()?.startsWith(prefix) == true ||
                it.text?.toString()?.startsWith(prefix) == true
        }

    private fun appNodes(): Sequence<AccessibilityNodeInfo> {
        val root = automation.rootInActiveWindow ?: return emptySequence()
        if (root.packageName?.toString() != targetContext.packageName) return emptySequence()
        return descendants(root).filter { it.isVisibleToUser }
    }

    private fun descendants(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        while (nodes.isNotEmpty()) {
            val node = nodes.removeFirst()
            if (node.packageName?.toString() != targetContext.packageName) continue
            yield(node)
            for (index in 0 until node.childCount) node.getChild(index)?.let(nodes::add)
        }
    }

    private fun <T : Any> await(label: String = "ekran durumu", timeoutMs: Long = 5_000, read: () -> T?): T {
        val until = SystemClock.uptimeMillis() + timeoutMs
        do {
            read()?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < until)
        error("Beklenen OBES ekran durumu görülmedi ($label).")
    }

    private fun capture(name: String): Double {
        waitForIdleSync()
        val completion = CountDownLatch(1)
        lateinit var bitmap: Bitmap
        var copied = false
        runOnMainSync {
            val window = activity.window
            val decor = window.decorView
            check(decor.hasWindowFocus()) { "OBES penceresi odakta değil." }
            bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, { result ->
                copied = result == PixelCopy.SUCCESS
                completion.countDown()
            }, Handler(Looper.getMainLooper()))
        }
        check(completion.await(4, TimeUnit.SECONDS) && copied) { "OBES pencere görüntüsü alınamadı." }
        try {
            val output = File(targetContext.filesDir, "demo-e2e").apply { mkdirs() }
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            var black = 0
            var total = 0
            for (y in 0 until bitmap.height step 12) for (x in 0 until bitmap.width step 12) {
                if (bitmap.getPixel(x, y) == Color.BLACK) black++
                total++
            }
            return black.toDouble() / total
        } finally {
            bitmap.recycle()
        }
    }
}
