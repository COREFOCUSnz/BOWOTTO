package nz.corefocus.firewall.game

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import nz.corefocus.firewall.BuildConfig
import nz.corefocus.firewall.lock.PasscodeActivity
import nz.corefocus.firewall.ui.FirewallTheme

/**
 * The launcher activity, and as far as anyone browsing the phone is concerned,
 * the whole app.
 *
 * Which game it shows depends on the build: Blockfall plays Tetris, Space
 * Flight flies a ship between rocks. Nothing here references the vault beyond
 * starting [PasscodeActivity] - no vault strings, no gallery icon, nothing in
 * the task switcher.
 */
class DecoyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val openPad = { startActivity(Intent(this, PasscodeActivity::class.java)) }
        setContent {
            FirewallTheme {
                if (BuildConfig.FLAVOR == "space") {
                    SpaceFlightScreen(onSecretItem = openPad)
                } else {
                    TetrisScreen(onSecretItem = openPad)
                }
            }
        }
    }
}
