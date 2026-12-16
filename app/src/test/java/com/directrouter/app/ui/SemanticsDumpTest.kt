package com.directrouter.app.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.HostShareMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.HostServiceState
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.ui.host.HostScreen
import com.directrouter.app.ui.theme.DirectRouterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Temporary diagnostic: dumps the semantics tree so we can see what Robolectric lays out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SemanticsDumpTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dumpHostTree() {
        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                HostScreen(
                    hostState = HostServiceState(status = ServiceStatus.STOPPED),
                    settings = RouterSettings(hostShareMode = HostShareMode.NATIVE_TETHERING),
                    onStartRouter = {},
                    onStopRouter = {},
                    onSelectShareMode = {},
                    onShowMessage = {},
                )
            }
        }
        println("=== TREE START ===")
        println(composeRule.onRoot().printToString(maxDepth = 12))
        println("=== TREE END ===")
    }
}
