package com.morps.sms.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morps.sms.ui.theme.MorpsHamGreen
import com.morps.sms.ui.theme.MorpsHamGreenBg
import com.morps.sms.ui.theme.MorpsSpamRed
import com.morps.sms.ui.theme.MorpsSpamRedBg
import com.morps.sms.util.UrlInspection

@Composable
fun UrlInspectorDialog(
    inspection: UrlInspection,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val (riskBg, riskFg, riskIcon) = when (inspection.riskLevel) {
        "High" -> Triple(MorpsSpamRedBg, MorpsSpamRed, Icons.Default.Warning)
        "Medium" -> Triple(Color(0x26FF9F0A), Color(0xFFFF9F0A), Icons.Default.Warning)
        else -> Triple(MorpsHamGreenBg, MorpsHamGreen, Icons.Default.CheckCircle)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (inspection.riskLevel == "Safe") Icons.Default.Link else Icons.Default.Warning,
                    contentDescription = null,
                    tint = riskFg
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "URL Security Inspector",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = riskBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = riskIcon,
                            contentDescription = null,
                            tint = riskFg,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Risk Level: ${inspection.riskLevel}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = riskFg
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = inspection.url,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (inspection.warningReason != null) {
                    Text(
                        text = inspection.warningReason,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("URL", inspection.url))
                Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                onDismiss()
            }) {
                Text("Copy URL")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
