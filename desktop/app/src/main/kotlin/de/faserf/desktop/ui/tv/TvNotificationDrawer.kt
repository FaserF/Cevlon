// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.state.DesktopAppController

/** Slide-over 10-ft TV Notification Center (Phone Link, Home Assistant, OTA updates). */
@Composable
fun TvNotificationDrawer(
    controller: DesktopAppController,
    language: String,
    onClose: () -> Unit,
) {
    val phoneLink by controller.phoneLink.state.collectAsState()
    val updates by controller.updateManager.state.collectAsState()
    val de = language == "de"

    Column(
        modifier = Modifier
            .width(420.dp)
            .fillMaxHeight()
            .background(Color(0xF50B111E))
            .border(1.dp, Color.White.copy(alpha = 0.12f))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (de) "Benachrichtigungen" else "Notifications", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TvActionPill(label = "✕", primary = false, accent = Color(0xFF38BDF8), onClick = onClose)
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            updates.available?.let { upd ->
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF38BDF8).copy(alpha = 0.16f))
                            .padding(14.dp),
                    ) {
                        Text("OTA Update v${upd.version}", color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold)
                        Text(if (de) "In Einstellungen -> System & Updates installieren" else "Install in Settings -> System & Updates", color = Color.White.copy(alpha = 0.78f), fontSize = 13.sp)
                    }
                }
            }

            if (phoneLink.notifications.isEmpty() && updates.available == null) {
                item {
                    Text(
                        if (de) "Keine neuen Benachrichtigungen." else "No new notifications.",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 15.sp,
                    )
                }
            }

            items(phoneLink.notifications) { n ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(14.dp),
                ) {
                    Text(n.title.ifBlank { n.appName }, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    if (n.text.isNotBlank()) {
                        Text(n.text, color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
