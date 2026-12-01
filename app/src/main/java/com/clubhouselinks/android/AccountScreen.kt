package com.clubhouselinks.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Signup / existing vendor access mirror the iOS SMS-verification endpoints.
 * The current iOS backend uses IDs without server-issued access tokens; this is NOT a
 * substitute for server authorization. Release is blocked until that is addressed.
 */
@Composable
fun AccountScreen(session: AccountSession, onLogin: (AccountSession) -> Unit, onSignOut: () -> Unit, readOnly: Boolean = false) {
    if(session.isVendor || session.isResident) {
        ContentColumn {
            Text("Account Settings", style = MaterialTheme.typography.headlineMedium)
            if(readOnly) Text("Read-only support view — no changes can be made to this resident account.", color=ClubhouseCyan)
            val communityName = session.neighborhoodName
                .takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()
                .ifBlank { "Neighborhood not assigned" }
            InfoCard(session.displayName, if(session.isVendor) "Vendor account" else "Resident · $communityName")
            Text("Account data is provided by the existing Clubhouse Links backend.")
            ProfileDetails(session)
            if(session.isVendor && !readOnly) VendorCommunityPartnerships(session.vendorId)
            if(!readOnly) OutlinedButton(onClick = onSignOut) { Text("Sign out on this device") }
        }
        return
    }
    ResidentSignupWizard(
        supportTestMode = false,
        onResidentCreated = onLogin,
        onCancel = onSignOut
    )
}

@Composable
private fun VendorCommunityPartnerships(vendorId: Int) {
    var communities by remember(vendorId) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var status by remember(vendorId) { mutableStateOf("Loading partnerships…") }
    LaunchedEffect(vendorId) {
        try {
            val profile = ClubhouseApi.vendorProfile(vendorId).getJSONObject("vendor")
            val rows = profile.getJSONArray("communities")
            communities = (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                val location = listOf("city", "state").mapNotNull { key ->
                    if (row.isNull(key)) null else row.optString(key).takeIf { it.isNotBlank() }
                }.joinToString(", ")
                row.getString("name") to location
            }
            status = "No active community partnerships."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Unable to load partnerships. Please reopen Account Settings."
        }
    }
    Text("Your Community Partnerships", style = MaterialTheme.typography.titleLarge)
    if (communities.isEmpty()) Text(status)
    communities.forEach { (name, location) -> InfoCard(name, location) }
}
