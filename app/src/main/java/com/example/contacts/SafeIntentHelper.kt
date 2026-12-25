package com.example.contacts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast

private const val TAG = "SafeIntentHelper"

fun normalizeDialPhone(phone: String): String {
    val trimmed = phone.trim()
    val hasLeadingPlus = trimmed.startsWith("+")
    val digitsOnly = trimmed.filter { it.isDigit() }
    if (digitsOnly.isEmpty()) return ""
    return if (hasLeadingPlus) "+$digitsOnly" else digitsOnly
}

fun safeStartActivity(
    context: Context,
    intent: Intent,
    fallbackErrorMessage: String = "No compatible app found on this device.",
): Boolean {
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No activity found for intent ${intent.action}", e)
        Toast.makeText(context, fallbackErrorMessage, Toast.LENGTH_SHORT).show()
        false
    } catch (e: Exception) {
        Log.w(TAG, "Failed launching intent ${intent.action}", e)
        Toast.makeText(context, fallbackErrorMessage, Toast.LENGTH_SHORT).show()
        false
    }
}

fun dialBusinessPhone(context: Context, phone: String): Boolean {
    val clean = normalizeDialPhone(phone)
    if (clean.isBlank()) {
        Toast.makeText(context, "No valid phone number for this business.", Toast.LENGTH_SHORT).show()
        return false
    }
    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))
    return safeStartActivity(context, intent, "No phone dialer app available.")
}

fun sendBusinessEmail(context: Context, email: String, body: String = ""): Boolean {
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank()) return false
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$cleanEmail")).apply {
        if (body.isNotBlank()) {
            putExtra(Intent.EXTRA_TEXT, body)
        }
    }
    return safeStartActivity(context, intent, "No email app installed.")
}

fun sendBusinessSms(context: Context, phone: String, body: String = ""): Boolean {
    val clean = normalizeDialPhone(phone)
    if (clean.isBlank()) return false
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
        if (body.isNotBlank()) {
            putExtra("sms_body", body)
        }
    }
    return safeStartActivity(context, intent, "No SMS app installed.")
}

fun openAddressInMaps(context: Context, address: String): Boolean {
    val cleanAddress = address.trim()
    if (cleanAddress.isBlank()) return false
    val geoUri = Uri.parse("geo:0,0?q=${Uri.encode(cleanAddress)}")
    return safeStartActivity(
        context,
        Intent(Intent.ACTION_VIEW, geoUri),
        "No maps app available to open address.",
    )
}

fun openWebsiteUrl(context: Context, url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return false
    val normalized = if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
    return safeStartActivity(
        context,
        Intent(Intent.ACTION_VIEW, Uri.parse(normalized)),
        "No browser installed to open website.",
    )
}
