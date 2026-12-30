// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SessionIsolationMode

/**
 * Shared Privacy, Session-Isolation & Free-Tier Suppression card rendered on Phone & TV Accounts.
 * - Defaults to Recommended `SEPARATE_PER_DEVICE` login (no dual-IP cookie sharing).
 * - Explicit opt-in Hub Sync toggle warns about dual-IP session revocation risks.
 * - Displays detected Free/Premium tier badges with 1-tap "Re-check Tier" and "Re-login separately".
 */
@Composable
fun PrivacyAndTierControlsCard(
    onRecheckTier: () -> Unit,
    onReloginSeparately: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val vault = remember(ctx) { MusicCredentialVault.forContext(ctx) }
    var privacy by remember { mutableStateOf(vault.readPrivacy()) }
    var spotifyTier by remember { mutableStateOf(vault.readSpotify()?.effectiveTier ?: AccountTier.UNKNOWN) }
    var ytTier by remember { mutableStateOf(vault.readYouTube()?.effectiveTier ?: AccountTier.UNKNOWN) }
    val sharingEnabled = privacy.sessionIsolationMode == SessionIsolationMode.SHARED_WITH_HUB_OPT_IN

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = Color(0xFF22C55E))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Separate Per-Device Login (Recommended)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "AES-256-GCM Keystore vault · zero telemetry · Phone, TV & Server stay isolated.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Spotify: ${FreeTierContentPolicy.badgeLabel(spotifyTier)} · YT: ${FreeTierContentPolicy.badgeLabel(ytTier)}",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        spotifyTier = vault.readSpotify()?.effectiveTier ?: AccountTier.UNKNOWN
                        ytTier = vault.readYouTube()?.effectiveTier ?: AccountTier.UNKNOWN
                        onRecheckTier()
                    },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text(stringResource(R.string.media_recheck_tier))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.media_free_tier_hide_paid), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Audiobooks, gated podcasts, members-only, paid movies, Connect receiver.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = privacy.strictFreeTierFiltering,
                    onCheckedChange = { checked ->
                        privacy = vault.updatePrivacy { it.copy(strictFreeTierFiltering = checked) }
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.media_incognito_mode), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Halts local & remote history, watchtime pings, and scrobbling.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = privacy.incognitoMode,
                    onCheckedChange = { checked ->
                        privacy = vault.updatePrivacy { it.copy(incognitoMode = checked) }
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.media_share_session_hub), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Optional. Sharing raw cookies across different IPs may trigger provider re-auth.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (sharingEnabled) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = sharingEnabled,
                    onCheckedChange = { checked ->
                        privacy = vault.updatePrivacy {
                            it.copy(
                                sessionIsolationMode = if (checked) SessionIsolationMode.SHARED_WITH_HUB_OPT_IN
                                else SessionIsolationMode.SEPARATE_PER_DEVICE,
                                allowHubSync = checked,
                            )
                        }
                    },
                )
            }
            if (sharingEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Color(0xFFF59E0B))
                    Text(
                        "Dual-IP risk active — recommended to re-login separately on each device.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFF59E0B),
                    )
                }
            }
            OutlinedButton(onClick = onReloginSeparately, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.media_reauth_separately))
            }
        }
    }
}
