package app.vpn.client.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PACKAGE = "ru.unclemisha.kvn"

@RunWith(AndroidJUnit4::class)
class LaunchProfile {
    @get:Rule val profile = BaselineProfileRule()

    @Test
    fun launchAndNavigate() = profile.collect(PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        val more = device.wait(Until.findObject(By.text("Ещё")), 5_000) ?: return@collect
        device.findObject(By.textStartsWith("Показать все"))?.let {
            it.click()
            device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
        }
        more.click()
        device.waitForIdle()
        device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
        device.findObject(By.text("Главная"))?.click()
    }
}

@RunWith(AndroidJUnit4::class)
class ColdLaunchBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()

    @Test
    fun withoutProfile() = measure(CompilationMode.None())

    @Test
    fun withProfile() = measure(CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require))

    private fun measure(mode: CompilationMode) = benchmark.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = mode,
        startupMode = StartupMode.COLD,
        iterations = 10,
        setupBlock = { pressHome() },
    ) { startActivityAndWait() }
}
