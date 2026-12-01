package com.morps.sms.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.collection.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morps.sms.util.ContactUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

// Fast in-memory caches to prevent repeated IPC and disk decoding
private val bitmapCache = LruCache<String, ImageBitmap>(150)
private val photoUriCache = LruCache<String, String>(250)
private val nonExistentPhotos = LruCache<String, Boolean>(250)

private val AvatarTints = listOf(
    Color(0xFF2B5B84),
    Color(0xFF2D6A4F),
    Color(0xFF7B4B94),
    Color(0xFF8C4A27),
    Color(0xFF3D5A80),
    Color(0xFF6D597A)
)

@Composable
fun ContactAvatar(
    name: String?,
    phoneNumber: String,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    photoUri: String? = null
) {
    val context = LocalContext.current
    val cleanNumber = remember(phoneNumber) { phoneNumber.trim() }
    val initialChar = remember(name) {
        name?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
    }
    val tintColor = remember(name, cleanNumber) {
        if (initialChar != null) {
            AvatarTints[abs((name ?: cleanNumber).hashCode()) % AvatarTints.size]
        } else {
            Color(0xFF3A3A3C)
        }
    }

    // Instant in-memory check without touching ContentResolver
    var currentUri by remember(cleanNumber, photoUri) {
        mutableStateOf(photoUri ?: photoUriCache.get(cleanNumber))
    }

    var avatarBitmap by remember(currentUri) {
        mutableStateOf(currentUri?.let { bitmapCache.get(it) })
    }

    // Resolve photo URI strictly in background (IO dispatcher) - NEVER blocks Main UI thread
    LaunchedEffect(cleanNumber, photoUri) {
        if (photoUri != null) {
            currentUri = photoUri
            photoUriCache.put(cleanNumber, photoUri)
        } else if (currentUri == null && nonExistentPhotos.get(cleanNumber) != true) {
            val resolved = withContext(Dispatchers.IO) {
                ContactUtils.getContactPhotoUri(context, cleanNumber)
            }
            if (resolved != null) {
                photoUriCache.put(cleanNumber, resolved)
                currentUri = resolved
            } else {
                nonExistentPhotos.put(cleanNumber, true)
            }
        }
    }

    // Decode Bitmap strictly on IO thread with stream closed via .use {}
    LaunchedEffect(currentUri) {
        val uriStr = currentUri
        if (uriStr != null && avatarBitmap == null) {
            val cached = bitmapCache.get(uriStr)
            if (cached != null) {
                avatarBitmap = cached
            } else {
                val decoded = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                            BitmapFactory.decodeStream(stream)?.asImageBitmap()
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (decoded != null) {
                    bitmapCache.put(uriStr, decoded)
                    avatarBitmap = decoded
                }
            }
        }
    }

    Crossfade(
        targetState = avatarBitmap,
        animationSpec = tween(durationMillis = 220),
        modifier = modifier.size(size),
        label = "avatarCrossfade"
    ) { bmp ->
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = name ?: phoneNumber,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(tintColor),
                contentAlignment = Alignment.Center
            ) {
                if (initialChar != null) {
                    Text(
                        text = initialChar,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = (size.value * 0.42f).sp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = name ?: phoneNumber,
                        tint = Color.White,
                        modifier = Modifier.size(size * 0.56f)
                    )
                }
            }
        }
    }
}
