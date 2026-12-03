package fr.jeuxgratuits.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.jeuxgratuits.app.ui.HomeScreen
import fr.jeuxgratuits.app.ui.theme.JeuxGratuitsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JeuxGratuitsTheme {
                HomeScreen()
            }
        }
    }
}
