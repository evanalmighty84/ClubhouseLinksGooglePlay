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
    var vendorSignIn by remember { mutableStateOf(false) }
    if (!vendorSignIn) {
        ResidentSignupWizard(
            supportTestMode = false,
            onResidentCreated = onLogin,
            onCancel = onSignOut,
            onVendorLogin = { vendorSignIn = true }
        )
        return
    }

    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var verifiedFor by remember { mutableStateOf("") }
    var needsNewResidentRegistration by remember { mutableStateOf(false) }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("vendor") }
    val validPhone = phone.length == 10
    fun launchAction(action: suspend () -> Unit) {
        if(!busy) scope.launch { busy = true; message = ""; try { action() } catch(e: Exception){ message=e.message ?: "Something went wrong" } finally {busy=false} }
    }
    ContentColumn {
        Text("Join Clubhouse Links", style=MaterialTheme.typography.headlineMedium, fontWeight=FontWeight.Bold)
        Text("Verify your mobile number before joining or accessing your vendor profile.")
        TextButton(onClick = { vendorSignIn = false }) { Text("‹ Back to Resident Signup") }
        SingleChoiceSegment(account, onChange = {
            account=it
            verified=false
            verifiedFor=""
            needsNewResidentRegistration=false
            code=""
            message=""
        }, first="resident", second="vendor")
        OutlinedTextField(
            value=phone, onValueChange={ new -> val digits=new.filter(Char::isDigit).take(10); if(digits!=phone){ verified=false; verifiedFor=""; needsNewResidentRegistration=false; code=""; message="" }; phone=digits },
            modifier=Modifier.fillMaxWidth(), label={Text("10-digit mobile phone")}, keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone), singleLine=true
        )
        Button(enabled=validPhone && !busy, onClick={launchAction {
            ClubhouseApi.sendVerification(phone)
            verified=false
            verifiedFor=""
            needsNewResidentRegistration=false
            code=""
            message="A verification code has been sent."
        }}) { Text(if(busy) "Working…" else "Send verification code") }
        OutlinedTextField(value=code,onValueChange={code=it.filter(Char::isDigit).take(6)},label={Text("6-digit verification code")},modifier=Modifier.fillMaxWidth(),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
        Button(enabled=validPhone && code.length==6 && !busy, onClick={launchAction {
            val response=ClubhouseApi.checkVerification(phone, code)
            if(response.optBoolean("success",false) && response.optBoolean("verified",false)){
                verified=true
                verifiedFor=phone
                message="Phone number verified successfully."
                if(account=="resident") {
                    // Do not show registration fields for an existing resident.
                    // A 404 means the verified phone has no resident account.
                    val existing=ClubhouseApi.residentLookupAfterVerification(phone)
                    val resident=existing?.optJSONObject("resident")
                    val residentId=resident?.optInt("id",0) ?: 0
                    if(residentId>0) {
                        onLogin(AccountSession(
                            accountType="resident",
                            residentId=residentId,
                            displayName=listOf(resident?.optString("first_name").orEmpty(), resident?.optString("last_name").orEmpty())
                                .filter(String::isNotBlank).joinToString(" "),
                            neighborhoodName=resident?.optString("neighborhood_name").orEmpty()
                        ))
                    } else if(existing==null) {
                        needsNewResidentRegistration=true
                        message="Phone number verified successfully. No existing resident account was found. Please complete registration."
                    } else {
                        needsNewResidentRegistration=false
                        message="Phone verified, but the existing account could not be loaded. Please try again; do not create a duplicate account."
                    }
                }
            } else message=response.optString("message", "Verification was not accepted")
        }}) { Text("Verify phone") }
        if(verified && verifiedFor==phone && account=="vendor") {
            Button(enabled=!busy, onClick={launchAction {
                val response=ClubhouseApi.vendorLookup(phone)
                val vendor=response?.optJSONObject("vendor")
                if(vendor==null) message="No vendor account was found for that phone number."
                else onLogin(AccountSession("vendor", vendorId=vendor.optInt("id"), displayName=vendor.optString("company_name")))
            }}) { Text("Open vendor account") }
        }
        if(verified && verifiedFor==phone && account=="resident" && needsNewResidentRegistration){
            OutlinedTextField(firstName,{firstName=it},Modifier.fillMaxWidth(),label={Text("First name")},singleLine=true)
            OutlinedTextField(lastName,{lastName=it},Modifier.fillMaxWidth(),label={Text("Last name")},singleLine=true)
            OutlinedTextField(address,{address=it},Modifier.fillMaxWidth(),label={Text("Street address")})
            OutlinedTextField(inviteCode,{inviteCode=it},Modifier.fillMaxWidth(),label={Text("Neighborhood or contractor invite code")})
            Text("The existing iOS signup flow requires a valid invite code.", style=MaterialTheme.typography.bodySmall)
            Button(enabled=!busy && firstName.isNotBlank() && lastName.isNotBlank() && inviteCode.isNotBlank(), onClick={launchAction {
                val result=ClubhouseApi.signUp(firstName.trim(),lastName.trim(),phone,address.trim(),inviteCode.trim())
                val resident=result.optJSONObject("resident")
                val id=resident?.optInt("id") ?: result.optInt("resident_id")
                if(id>0) onLogin(AccountSession("resident",residentId=id,displayName="${firstName.trim()} ${lastName.trim()}",neighborhoodName=resident?.optString("neighborhood_name").orEmpty()))
                else message=result.optString("message","Signup response did not contain a resident account")
            }}) { Text("Create resident account") }
        }
        if(message.isNotBlank()) {
            Text(message, color=if(message.startsWith("Phone number verified successfully")) ClubhouseCyan else MaterialTheme.colorScheme.onBackground)
        }
        InfoCard("Security before Play release", "The existing server needs authenticated resident/vendor sessions and per-account authorization. Phone verification alone cannot secure all current API routes.")
    }
}
@Composable
private fun SingleChoiceSegment(selected: String, onChange: (String)->Unit, first: String, second: String){
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected==first,onClick={onChange(first)},label={Text("Resident")})
        FilterChip(selected==second,onClick={onChange(second)},label={Text("Vendor")})
    }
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
