package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.WifiNetworkHelper
import com.example.WifiNetworkStatus

@Composable
fun TargetWifiSection(
    targetGatewayIp: String,
    captivePortalOnly: Boolean,
    wifiStatus: WifiNetworkStatus,
    onTargetGatewayChange: (String) -> Unit,
    onUseCurrentGateway: (String) -> Unit,
    onCaptivePortalOnlyChange: (Boolean) -> Unit
) {
    val normalizedTarget = WifiNetworkHelper.normalizeGatewayIp(targetGatewayIp)
    val isTargetingGateway = normalizedTarget.isNotEmpty()
    val isCurrentMatch = isTargetingGateway &&
        wifiStatus.isConnectedToWifi &&
        WifiNetworkHelper.isGatewayMatch(wifiStatus.gatewayIp, normalizedTarget)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
            .border(
                width = 1.dp,
                color = if (isCurrentMatch) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
                },
                shape = RoundedCornerShape(12.dp)
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Live current Wi-Fi gateway status row + one-tap "Use Current"
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (wifiStatus.isConnectedToWifi) Icons.Default.Wifi else Icons.Default.WifiOff,
                    contentDescription = null,
                    tint = if (wifiStatus.isConnectedToWifi) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp)
                )
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val statusText = when {
                        wifiStatus.isConnectedToWifi && wifiStatus.gatewayIp != null ->
                            stringResource(R.string.target_wifi_connected_gateway, wifiStatus.gatewayIp)
                        wifiStatus.isConnectedToWifi ->
                            stringResource(R.string.target_wifi_connected_no_gateway)
                        else ->
                            stringResource(R.string.target_wifi_disconnected)
                    }
                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isCurrentMatch) {
                        Text(
                            text = stringResource(R.string.target_wifi_match_badge),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    if (wifiStatus.isCaptivePortal) {
                        Text(
                            text = stringResource(R.string.target_wifi_portal_badge),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            if (wifiStatus.isConnectedToWifi &&
                wifiStatus.gatewayIp != null &&
                !isCurrentMatch
            ) {
                TextButton(
                    onClick = { onUseCurrentGateway(wifiStatus.gatewayIp) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("use_current_wifi_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.target_wifi_use_current),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        OutlinedTextField(
            value = targetGatewayIp,
            onValueChange = onTargetGatewayChange,
            label = {
                Text(
                    text = stringResource(R.string.target_gateway_label),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            },
            placeholder = {
                Text(
                    text = stringResource(R.string.target_gateway_placeholder),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Router,
                    contentDescription = null,
                    tint = if (isTargetingGateway) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = if (targetGatewayIp.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onTargetGatewayChange("") },
                        modifier = Modifier.testTag("clear_target_gateway_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.target_gateway_clear_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("target_gateway_input"),
            shape = RoundedCornerShape(12.dp),
            colors = textFieldColors(),
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.captive_portal_only_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.captive_portal_only_subtitle),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = captivePortalOnly,
                onCheckedChange = onCaptivePortalOnlyChange,
                modifier = Modifier.testTag("captive_portal_only_switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurface,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }

        val helperText = when {
            isTargetingGateway && captivePortalOnly ->
                stringResource(R.string.target_helper_gateway_portal, normalizedTarget)
            isTargetingGateway ->
                stringResource(R.string.target_helper_gateway, normalizedTarget)
            captivePortalOnly ->
                stringResource(R.string.target_helper_portal)
            else ->
                stringResource(R.string.target_helper_any)
        }
        Text(
            text = helperText,
            fontSize = 11.sp,
            color = if (isTargetingGateway || captivePortalOnly) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
