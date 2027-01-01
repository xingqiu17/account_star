package com.asterfall.accountbook.feature.capture

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import androidx.core.net.toUri
import com.asterfall.accountbook.MainActivity
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator.Step
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal const val WATCH_MILLIS = 400L
private const val NAV_MILLIS = 20_000L
private const val NAV_WAIT = 300L
private const val MAX_NAV_CLICKS = 4
private const val MAX_UNKNOWN_FRAMES = 6
private const val ALIPAY_BILLS = "alipays://platformapi/startapp?appId=20000003"

internal class BillAutomation(private val service: BillAccessibilityService) :
    BillBatch,
    BillScreen {
    private var job: Job? = null
    private var target = ""
    private var origin: String? = null
    private val window = BillWindow()
    private var scanned: BillFrame? = null
    private var navigating = false
    private var revision: Long? = null
    val running get() = job != null

    override suspend fun run(block: suspend BillScreen.() -> Unit) = coroutineScope {
        check(!running && service.authorized())
        service.pauseRealtime()
        job = currentCoroutineContext()[Job]
        val watch = launch {
            while (true) {
                delay(WATCH_MILLIS)
                inspect()
            }
        }
        try {
            block()
            verify()
            service.launch(Intent(service, MainActivity::class.java))
        } finally {
            watch.cancel()
            job = null
            revision = null
            window.reset()
            scanned = null
            target = ""
            origin = null
            navigating = false
        }
    }

    fun abort() = job?.cancel()

    fun onEvent(event: AccessibilityEvent) {
        if (!running) return
        val pkg = event.packageName?.toString()
        when {
            pkg != target && pkg != origin -> abort()

            event.isPassword || event.text.any { !BillGuard.safe(it) } -> abort()

            event.contentDescription?.let { !BillGuard.safe(it) } == true -> abort()

            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                check(window.permits(event.windowId))
                inspect()
            }
        }
    }

    override suspend fun open(session: BillSyncSessionContext) {
        val pkg = session.provider.targetPackage
        if (target.isNotEmpty()) verify()
        val from = target.ifEmpty { service.packageName }
        check(job?.isActive == true && service.authorized(session.expectedConfigRevision))
        check(service.rootInActiveWindow?.packageName?.toString() == from)
        revision = session.expectedConfigRevision
        origin = from
        target = pkg
        window.reset()
        scanned = null
        navigating = true
        launchBillApp(
            session.provider,
            { service.launch(Intent(Intent.ACTION_VIEW, ALIPAY_BILLS.toUri()).setPackage(pkg)) },
            { service.launch(checkNotNull(service.packageManager.getLaunchIntentForPackage(it))) }
        )
        withTimeout(NAV_MILLIS) { navigate(session.provider) }
        window.arrived()
        navigating = false
    }

    private suspend fun navigate(provider: BillSyncProvider) {
        val navigator = WeChatNavNavigator()
        var clicks = 0
        var waits = 0
        while (true) {
            delay(NAV_WAIT)
            val frame = inspect() ?: continue
            val height = service.resources.displayMetrics.heightPixels
            val step = withContext(Dispatchers.IO) {
                when {
                    provider == BillSyncProvider.WECHAT -> frame.navigationStep(navigator, height)
                    billPage(provider, frame.lines) -> Step.ARRIVED
                    else -> Step.WAIT
                }
            }
            when (step) {
                Step.ARRIVED -> return

                Step.REJECT -> error("未知微信页面")

                Step.WAIT -> check(
                    provider != BillSyncProvider.WECHAT || ++waits <= MAX_UNKNOWN_FRAMES
                )

                else -> {
                    check(++clicks <= MAX_NAV_CLICKS)
                    waits = 0
                    tap(frame, step)
                }
            }
        }
    }

    private suspend fun tap(frame: BillFrame, step: Step) {
        val metrics = service.resources.displayMetrics
        val label = withContext(Dispatchers.IO) {
            frame.navigationTarget(step, metrics.heightPixels)
        }
        val tap = RpaGesture.tap(checkNotNull(label), metrics.widthPixels, metrics.heightPixels)
        RpaGesture.send(service, tap) { id ->
            check(frame.window == id && frame.unchanged(checkNotNull(inspect())))
            // 只有双锚点确认的导航动作可以引起一次窗口切换，翻页永不解锁窗口。
            window.expectNavigation()
        }
    }

    override suspend fun scroll(frame: BillFrame, towardTop: Boolean) {
        val stroke = if (target == ALIPAY_PACKAGE) {
            RpaGesture.scrollAlipay
        } else {
            RpaGesture.scrollWechat
        }
        val direction = if (towardTop) stroke.copy(from = stroke.to, to = stroke.from) else stroke
        RpaGesture.send(service, direction) { id ->
            check(!navigating && frame.window == id)
            check(frame.unchanged(checkNotNull(inspect())))
        }
    }

    override fun verify() {
        check(!navigating && checkNotNull(scanned).unchanged(checkNotNull(inspect())))
    }

    override fun read(): BillFrame = checkNotNull(inspect()).also { scanned = it }

    private fun inspect(): BillFrame? {
        check(job?.isActive == true && service.authorized(revision))
        val pkg = service.rootInActiveWindow?.packageName?.toString()
        if (origin != null && pkg == origin) return null
        check(pkg == target)
        origin = null
        return service.frame(target, window.pinned) {
            job?.isActive == true && service.authorized(revision)
        }.also { window.observe(it.window) }
    }
}

private fun BillAccessibilityService.launch(intent: Intent) {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private val wallet = Regex("钱包(?:[¥￥ ，,].*)?")

internal fun launchBillApp(
    provider: BillSyncProvider,
    deepLink: () -> Unit,
    launchPackage: (String) -> Unit
) {
    if (provider == BillSyncProvider.ALIPAY) {
        try {
            return deepLink()
        } catch (_: ActivityNotFoundException) {
            // 当前版本未注册账单深链。
        } catch (_: SecurityException) {
            // 客户端限制外部深链，只尝试公开的启动入口。
        }
    }
    launchPackage(provider.targetPackage)
}

internal fun Step.matches(label: String) = when (this) {
    Step.ME -> label == "我"
    Step.SERVICES -> label == "服务" || label == "支付"
    Step.WALLET -> wallet.matches(label)
    Step.BILL -> label == "账单" || label == "查看账单"
    else -> false
}
