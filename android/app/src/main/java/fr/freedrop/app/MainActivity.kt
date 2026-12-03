package fr.freedrop.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.freedrop.app.ui.HomeScreen
import fr.freedrop.app.ui.theme.FreeDropTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FreeDropTheme {
                HomeScreen()
            }
        }
    }
}
