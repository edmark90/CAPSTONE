package com.example.smartplantcare.ui.theme.screens.homescreen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.smartplantcare.iot.SharedBoxWelcome

@Composable
internal fun SharedBoxWelcomeDialog(welcome: SharedBoxWelcome, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HomeColors.SurfaceWhite,
        title = {
            Text("Welcome from ${welcome.displayOwnerName}!", fontFamily = HomeInterFont,
                fontWeight = FontWeight.Bold, color = HomeColors.TextPrimary, textAlign = TextAlign.Center,
                fontSize = 20.sp, lineHeight = 27.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth())
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(80.dp).clip(CircleShape).background(HomeColors.SoftMint)
                    .semantics { contentDescription = "Profile of ${welcome.displayOwnerName}" },
                    contentAlignment = Alignment.Center) {
                    // Remains visible while loading and whenever there is no photo or the URL fails.
                    Text(welcome.ownerInitial, fontFamily = HomeInterFont, fontSize = 32.sp,
                        fontWeight = FontWeight.Bold, color = HomeColors.ForestPrimary)
                    welcome.photoUrl?.let { url ->
                        AsyncImage(model = url, contentDescription = null,
                            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    }
                }
                Text(welcome.displayOwnerName, fontFamily = HomeInterFont, fontWeight = FontWeight.SemiBold,
                    color = HomeColors.TextPrimary, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (welcome.ownerEmail.isNotBlank()) Text(welcome.ownerEmail, fontFamily = HomeInterFont,
                    color = HomeColors.TextSecondary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text("You have joined ${welcome.boxName.ifBlank { "SmartPlantCare Box" }}. " +
                    "Your access: ${welcome.role.label}.", fontFamily = HomeInterFont,
                    color = HomeColors.TextSecondary, textAlign = TextAlign.Center)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Open plant box", color = HomeColors.ForestPrimary) } }
    )
}
