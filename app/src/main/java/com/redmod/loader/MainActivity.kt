package com.redmod.loader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE53935),
                    onPrimary = Color.White,
                    secondary = Color(0xFFFF7043),
                    background = Color(0xFF0E0E12),
                    surface = Color(0xFF17171D),
                    surfaceVariant = Color(0xFF23232B),
                    onBackground = Color(0xFFECECEC),
                    onSurface = Color(0xFFECECEC),
                    error = Color(0xFFFF6B6B)
                )
            ) {
                App()
            }
        }
    }
}
