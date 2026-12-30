// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.FaserfEcosystemHost

/**
 * Compact cross-platform Quick Controls strip for Eye Care:
 * live Kelvin status, 1-tap Filter toggle, and 2h Cinema Pause toggle.
 */
@Composable
fun WellbeingQuickControlsRow(
    ecosystem: FaserfEcosystemHost,
    modifier: Modifier = Modifier,
) {
    val tuning by ecosystem.tuning.state.collectAsState()
    val eyeState by ecosystem.eyeCare.targetState.collectAsState()
    val paused = eyeState.cinemaPaused
    val active = tuning.eyeCareEnabled && !paused

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = { ecosystem.tuning.setByKey("eye_care_enabled", (!tuning.eyeCareEnabled).toString()) },
            shape = RoundedCornerShape(999.dp),
            color = if (active) Color(0x33F59E0B) else Color(0x1EFFFFFF),
            border = BorderStroke(1.dp, if (active) Color(0x88F59E0B) else Color(0x2EFFFFFF)),
        ) {
            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (active) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                    tint = if (active) Color(0xFFFBBF24) else Color(0xB8CBD5E1),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = when {
                        paused -> "Cinema"
                        active && eyeState.active -> "${eyeState.kelvin}K"
                        tuning.eyeCareEnabled -> "Eye Care"
                        else -> "Filter Off"
                    },
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Surface(
            onClick = { ecosystem.eyeCare.toggleCinemaPause2h() },
            shape = RoundedCornerShape(999.dp),
            color = if (paused) Color(0x33F59E0B) else Color(0x1AFFFFFF),
            border = BorderStroke(1.dp, if (paused) Color(0x88F59E0B) else Color(0x26FFFFFF)),
        ) {
            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PauseCircle, contentDescription = null, tint = if (paused) Color(0xFFFBBF24) else Color(0xB8CBD5E1), modifier = Modifier.size(15.dp))
                Text(if (paused) "End Pause" else "2h Pause", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
