package com.obes.app.debug

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.lifecycle.ViewModelProvider
import com.obes.app.MainActivity
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.profile.UniversityProfiles
import com.obes.app.ui.ObesEvent
import com.obes.app.ui.ObesViewModel
import com.obes.app.ui.nativeLoginBlockReason
import dagger.hilt.EntryPoint
import dagger.hilt.EntryPoints
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** USB smoke test. Uses the real Compose accessibility tree and only the OBES window. */
class DemoSmokeInstrumentation : Instrumentation() {
    private lateinit var activity: Activity
    private lateinit var automation: UiAutomation
    private var flow: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        flow = arguments?.getString("flow")
        start()
    }

    override fun onStart() {
        val result = Bundle()
        result.putInt("obesPid", android.os.Process.myPid())
        val status = try {
            automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val report = when (flow) {
                "native-login" -> {
                    exerciseNativeLogin()
                    "Native giriş ekranı, parola kontrolü, varsayılan kapalı onay, canlı güvenlik görseli ve WebView ile Demo seçenekleri doğrulandı."
                }
                "live-agno" -> exerciseLiveAgno()
                "workspace" -> exerciseWorkspace()
                "secondary-login" -> exerciseWorkspace(checkLogin = true)
                "secondary-captcha" -> exerciseSecondaryCaptcha()
                "startup" -> runBlocking {
                    lateinit var model: ObesViewModel
                    runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
                    check(withTimeoutOrNull(10_000) { model.state.first { it.ready } } != null) { "OBES yüklenemedi." }
                    "OBES cihazda açıldı ve tercih durumu yüklendi."
                }
                else -> {
                    exerciseDemo()
                    "OBES Demo E2E: Özet, Notlar, Program, Devamsızlık, Ayarlar; AGNO değişimi/sıfırlama ve AMOLED doğrulandı."
                }
            }
            result.putString("stream", "$report\n")
            Activity.RESULT_OK
        } catch (failure: Exception) {
            result.putString("stream", "OBES cihaz testi başarısız: ${failure.message}\n")
            Activity.RESULT_CANCELED
        }
        finish(status, result)
    }

    private fun exerciseLiveAgno(): String {
        val canReadWindow = runCatching {
            await("OBES ana ekranı", timeoutMs = 8_000) { find("Özet sekmesi") ?: find("Demo Modu ile İncele") }
        }.isSuccess
        if (!canReadWindow) return exerciseLiveAgnoRefreshAction()
        check(find("Özet sekmesi") != null && find("Demo Modu") == null) { "Aktif bir gerçek OBS hesabı gerekli." }
        click("Özet sekmesi")
        await("AGNO kartı") { find("Genel Ortalama (AGNO)") }
        click(scrollTo("Yenile"), "Yenile")
        val result = await("canlı yenilemenin sonu", timeoutMs = 65_000) {
            when {
                find("Veriler güncellendi.") != null -> "tamamlandı"
                find("Oturumu Yenile") != null || find("Demo Modu ile İncele") != null -> "oturum doğrulaması gerekli"
                findPrefix("OBS’ye ulaşılamadı") != null || findPrefix("Yenilemek için") != null -> "yenileme sonuçlanmadı"
                else -> null
            }
        }
        if (result != "tamamlandı") return "Canlı yenileme: $result."
        if (find("Genel Ortalama (AGNO)") == null) scrollTo("Genel Ortalama (AGNO)", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        val label = await("yenilenen AGNO kartı") { find("Genel Ortalama (AGNO)") }
        val box = Rect().also(label::getBoundsInScreen)
        val value = appNodes().any { node ->
            val text = node.text?.toString() ?: return@any false
            val bounds = Rect().also(node::getBoundsInScreen)
            text.matches(Regex("[0-4][,.][0-9]{2}")) && bounds.top >= box.bottom && bounds.left == box.left
        }
        return if (value) "Canlı yenileme tamamlandı, AGNO görünüyor." else "Canlı yenileme tamamlandı, AGNO alanı boş."
    }

    private fun exerciseLiveAgnoRefreshAction(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val initial = withTimeoutOrNull(10_000) { model.state.first { it.ready } }
        check(initial?.preferences?.active is StudyAccount.Real) { "Aktif bir gerçek OBS hesabı gerekli." }
        val notice = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }
        runOnMainSync { model.refresh() }
        val result = withTimeoutOrNull(65_000) { notice.await() }
        notice.cancel()
        if (result != ObesEvent.Message("Veriler güncellendi.")) {
            return@runBlocking "Ekran ağacı erişilemedi; Yenile eyleminden başarı yanıtı alınmadı."
        }
        val hasAgno = withTimeoutOrNull(3_000) { model.state.first { it.averages.overall != null } } != null
        if (hasAgno) "Ekran ağacı erişilemedi; Yenile eylemi tamamlandı ve yerel AGNO önbellekte var."
        else "Ekran ağacı erişilemedi; Yenile eylemi tamamlandı ve yerel AGNO alanı boş."
    }

    private fun exerciseWorkspace(checkLogin: Boolean = false): String {
        await("Bölüm geçişi") { find("Özet sekmesi") ?: find("Öğrenci Bilgi Sistemi") }
        if (find("Demo Modu") != null) {
            click("Ayarlar sekmesi")
            click(scrollTo("Demo Modunu Kapat"), "Demo Modunu Kapat")
        } else if (find("Birincil Bölüme Dön") != null) {
            click("Birincil Bölüme Dön")
        }
        val target = find("İkincil Bölüm sekmesi") ?: scrollTo("İkincil Bölüm")
        click(target, "İkincil Bölüm")
        if (checkLogin) {
            await("İkincil Bölüm giriş formu") { find("Öğrenci Bilgi Sistemi") }
            lateinit var model: ObesViewModel
            runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
            val challenge = runBlocking {
                withTimeoutOrNull(20_000) {
                    model.nativeLogin.first { it.target?.slot == AccountSlot.SECONDARY && (it.image != null || it.error != null) }
                }
            }
            check(challenge?.image != null) { "İkincil Bölüm güvenlik görseli otomatik yüklenmedi." }
            scrollTo("OBS güvenlik görseli")
            check(!loginButton().isEnabled) { "Boş giriş formunda düğme etkin." }
            fillLoginField("Öğrenci numarası / Kullanıcı adı", "fixture-user", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            fillLoginField("Parola", "fixture-password", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            fillLoginField("Görseldeki güvenlik kodu", "1234", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            check(loginButton().isEnabled) { "Tamamlanan ikincil giriş formunda düğme etkinleşmedi." }
            scrollTo("Birincil Bölüme Dön", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        }
        click("Birincil Bölüme Dön")
        await("Birincil Bölüm") {
            if (find("Birincil Bölüme Dön") != null) null else find("Özet sekmesi") ?: find("Öğrenci Bilgi Sistemi")
        }
        return if (checkLogin) {
            "İkincil giriş ekranı, otomatik güvenlik görseli, giriş düğmesinin boş/dolu form durumları ve Birincil Bölüme dönüş doğrulandı."
        } else "İkincil Bölüm açıldı ve Birincil Bölüme dönüş doğrulandı."
    }

    private fun loginButton(): AccessibilityNodeInfo {
        val label = scrollTo("Giriş Yap")
        return checkNotNull(generateSequence(label) { it.parent }
            .takeWhile { it.packageName?.toString() == targetContext.packageName }
            .firstOrNull { it.isClickable }) { "Giriş Yap düğmesinin erişilebilirlik öğesi bulunamadı." }
    }

    private fun fillLoginField(label: String, value: String, direction: Int) {
        val node = scrollTo(label, direction)
        val field = generateSequence(node) { it.parent }.take(3)
            .takeWhile { it.packageName?.toString() == targetContext.packageName }
            .firstOrNull { it.isEditable } ?: error("OBES giriş alanı düzenlenemedi ($label).")
        val text = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) { "OBES giriş alanı doldurulamadı ($label)." }
        waitForIdleSync()
    }

    private fun exerciseSecondaryCaptcha(): String = runBlocking {
        val services = EntryPoints.get(targetContext.applicationContext, SecondaryCaptchaTestEntryPoint::class.java)
        val profile = services.profiles().load().first { it.nativeLogin != null }
        val attempt = withTimeoutOrNull(20_000) { services.login().prepare(profile, AccountSlot.SECONDARY) }
            ?: error("İkincil Bölüm güvenlik görseli zamanında yüklenmedi.")
        check(attempt.slot == AccountSlot.SECONDARY)
        check(attempt.fields.any { it.first == "__VIEWSTATE" && it.second.isNotBlank() })
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(attempt.image, 0, attempt.image.size)) {
            "İkincil Bölüm güvenlik görseli okunamadı."
        }
        bitmap.recycle()
        check(nativeLoginBlockReason(false, false, true, "", "", "") != null)
        check(nativeLoginBlockReason(false, false, true, "fixture", "fixture", "1234") == null)
        "İkincil Bölüm için canlı güvenlik görseli, WebForms oturumu ve giriş düğmesi mantığı cihazda doğrulandı."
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
        await("Özet kartı") { find("Genel Ortalama (AGNO)") }
        capture("overview")

        click("Notlar sekmesi")
        click("AGNO Simülatörü")
        waitForIdleSync()
        if (projectedValue() == null) scrollTo("Simüle AGNO ", prefix = true)
        val original = projectedGrade()
        capture("grades")
        trace("Simülatör açıldı $original")
        scrollTo("DEMO101 harf notu seç")
        click("DEMO101 harf notu seç")
        click("AA")
        trace("DEMO101 için AA seçildi")
        scrollTo("Sıfırla", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        if (projectedValue() == null) scrollTo("Simüle AGNO ", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, prefix = true)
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

    private fun scrollTo(
        label: String,
        direction: Int = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        prefix: Boolean = false,
    ): AccessibilityNodeInfo {
        fun locate() = if (prefix) findPrefix(label) else find(label)
        repeat(8) {
            locate()?.let { return it }
            val alternative = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            val scrolled = appNodes().any { node ->
                node.actionList.any { (it.id == direction || it.id == alternative) && node.performAction(it.id) }
            }
            if (!scrolled) swipe(direction, label)
            SystemClock.sleep(340)
        }
        return await(label, read = ::locate)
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

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SecondaryCaptchaTestEntryPoint {
    fun profiles(): UniversityProfiles
    fun login(): ProlizDirectLoginClient
}
