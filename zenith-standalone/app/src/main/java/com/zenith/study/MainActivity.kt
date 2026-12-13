package com.zenith.study

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.room.Room

class MainActivity : ComponentActivity() {
    private var lightTheme by mutableStateOf(false)
    private val database by lazy {
        Room.databaseBuilder(applicationContext, ZenithDatabase::class.java, "zenith-study.db")
            .addMigrations(ZENITH_DB_MIGRATION_1_2)
            .build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lightTheme = getSharedPreferences("zenith-settings", MODE_PRIVATE).getBoolean("light_theme", false)
        renderZenith()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate() // Notification taps can open the due topic in the revision queue.
    }

    private fun renderZenith() {
        setContent {
            val scope = rememberCoroutineScope()
            ZenithTheme(isLight = lightTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppPalette.Background,
                    contentColor = AppPalette.TextPrimary,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.School,
                                contentDescription = null,
                                tint = AppPalette.Accent,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(9.dp))
                            Column {
                                Text(
                                    "ZENITH",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AppPalette.Accent,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Your independent study system",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppPalette.TextMuted,
                                )
                            }
                        }
                        ZenithScreen(
                            database.zenithStateDao(), database.hourlyCalendarDao(), scope,
                            isLightTheme = lightTheme,
                            onThemeChange = { light ->
                                lightTheme = light
                                getSharedPreferences("zenith-settings", MODE_PRIVATE).edit().putBoolean("light_theme", light).apply()
                            },
                        )
                    }
                }
            }
        }
    }
}
