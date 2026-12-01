package com.clubhouselinks.android

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Debug-only device enrollment identifier. It is NOT an APNs or FCM push token,
 * nor a credential by itself. The backend requires an explicit active, support-
 * enabled vendor device record for this exact identifier.
 * Never commit this token or place it in screenshots/logs.
 */
internal object SupportDeviceIdentity {
    fun getOrCreate(context: Context): String {
        val prefs = context.getSharedPreferences("clubhouse_qa_support_device", Context.MODE_PRIVATE)
        prefs.getString("token", null)?.let { if (it.length == 64) return it }
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val token = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        prefs.edit().putString("token", token).apply()
        return token
    }
}

/** Android native translation of iOS SupportResidentPickerView.
 * Search results and selected resident come exclusively from authorized backend
 * endpoints. This never modifies the vendor's persisted login.
 */
@Composable
fun SupportResidentScreen(
    vendor: AccountSession,
    onClose: () -> Unit,
    onResidentSelected: (AccountSession) -> Unit
) {
    val context = LocalContext.current
    val token = remember { SupportDeviceIdentity.getOrCreate(context) }
    val scope = rememberCoroutineScope()
    var verifiedDevice by remember(vendor.vendorId) { mutableStateOf(false) }
    var authPending by remember(vendor.vendorId) { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var residents by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var switchingId by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var adminKey by remember { mutableStateOf("") }
    var vendorPreview by remember { mutableStateOf(false) }

    fun checkAuthorization() {
        scope.launch {
            authPending = true
            verifiedDevice = false
            try {
                // Same empty search the iOS app uses to check device authorization.
                ClubhouseApi.searchSupportResidents(vendor.vendorId, token, "")
                verifiedDevice = true
                error = ""
            } catch(e: Exception) {
                error = "Support access has not been authorized for this Android device. " +
                    "An administrator must enroll it for your support-enabled vendor. " +
                    (e.message ?: "")
            } finally { authPending = false }
        }
    }

    LaunchedEffect(vendor.vendorId) { if (vendor.isVendor && BuildConfig.DEBUG) checkAuthorization() }
    ContentColumn {
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
            Text("Support Mode", style=MaterialTheme.typography.headlineMedium, fontWeight=FontWeight.Bold)
            TextButton(onClick=onClose) { Text("Cancel") }
        }
        Text("Search for the resident account you want to troubleshoot.")
        if (!vendor.isVendor || !BuildConfig.DEBUG) {
            Text("This screen is available only to authorized vendor support devices in debug builds.")
        } else {
            if (authPending) CircularProgressIndicator()
            if (error.isNotBlank()) Text(error, color=MaterialTheme.colorScheme.error)
            if (!verifiedDevice) {
                Text("Authorization required", fontWeight=FontWeight.Bold)
                Text("This debug-device identifier must be registered as an active support device for the signed-in vendor. It is not an Android push notification token.")
                Text("Full enrollment identifier (64 characters)",
                    color=ClubhouseCyan, fontWeight=FontWeight.Bold)
                SelectionContainer {
                    Surface(
                        color=MaterialTheme.colorScheme.surfaceVariant,
                        shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        modifier=Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            token.chunked(16).forEach { chunk ->
                                Text(chunk, fontFamily=FontFamily.Monospace,
                                    style=MaterialTheme.typography.bodyMedium,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Text("Four rows of 16 characters. The emulator clipboard may not sync to your Mac. Keep the identifier private.",
                    style=MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Clubhouse Links QA support device", token))
                }) { Text("Copy enrollment identifier") }
                OutlinedButton(onClick={checkAuthorization()}, enabled=!authPending) {
                    Text("Check authorization again")
                }
            } else {
                if(vendor.vendorId==35) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected=!vendorPreview,onClick={vendorPreview=false;error=""},label={Text("Residents")})
                        FilterChip(selected=vendorPreview,onClick={vendorPreview=true;error="";adminKey=""},label={Text("Vendors")})
                    }
                }
                if(vendorPreview && vendor.vendorId==35) {
                    SupportVendorPreview(token, onClose)
                } else {
                if(vendor.vendorId==35) {
                    OutlinedTextField(adminKey,{adminKey=it},label={Text("Administrator key (optional)")},
                        visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier=Modifier.fillMaxWidth(),singleLine=true)
                    Text("Enter your administrator key for event and roster access, or leave blank for read-only support.")
                }
                OutlinedTextField(
                    value=query, onValueChange={query=it},
                    label={Text("Name, phone, address or ID")},
                    modifier=Modifier.fillMaxWidth(),
                    singleLine=true
                )
                Button(onClick={
                    scope.launch {
                        if (query.trim().length < 2) {
                            error="Enter at least 2 characters."
                            residents=emptyList()
                            return@launch
                        }
                        busy=true;error=""
                        try {
                            val response=ClubhouseApi.searchSupportResidents(vendor.vendorId,token,query.trim())
                            val arr=response.optJSONArray("residents") ?: JSONArray()
                            residents=(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}
                            if(residents.isEmpty())error="No residents matched that search."
                        }catch(e:Exception){
                            residents=emptyList()
                            error=e.message ?: "Unable to search residents."
                        }finally{busy=false}
                    }
                },enabled=!busy) { Text(if(busy) "Searching…" else "Search residents") }
                if(busy) CircularProgressIndicator()
                residents.forEach { person ->
                    val id=person.optInt("id")
                    val name=listOf(person.optString("first_name"),person.optString("last_name"))
                        .filter(String::isNotBlank).joinToString(" ").ifBlank{"Resident #$id"}
                    val description=listOf(
                        person.optString("address"),
                        person.optString("phone"),
                        "Resident ID: $id"
                    ).filter(String::isNotBlank).joinToString("\n")
                    InfoCard(name,description,if(switchingId==id) "Opening…" else "View resident") {
                        if(switchingId!=0)return@InfoCard
                        scope.launch {
                            switchingId=id;error=""
                            try{
                                val response=ClubhouseApi.switchSupportResident(vendor.vendorId,token,id)
                                val resident=response.optJSONObject("resident")
                                    ?: throw IllegalStateException("Support server did not return a resident.")
                                val residentId=resident.optInt("id")
                                if(residentId<=0)throw IllegalStateException("Invalid resident profile.")
                                val residentName=listOf(resident.optString("first_name"),resident.optString("last_name"))
                                    .filter(String::isNotBlank).joinToString(" ")
                                val admin=if(vendor.vendorId==35 && adminKey.isNotBlank())
                                    ClubhouseApi.verifySupportAdmin(vendor.vendorId,token,residentId,adminKey)
                                    else JSONObject()
                                adminKey=""
                                onResidentSelected(AccountSession(
                                    accountType="resident", residentId=residentId,
                                    displayName=residentName,
                                    supportEventToken=admin.optString("event_access_token").takeUnless{it=="null"}.orEmpty(),
                                    boardAccessToken=admin.optString("board_access_token").takeUnless{it=="null"}.orEmpty(),
                                    neighborhoodName=resident.optString("neighborhood_name", "")
                                        .takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()
                                ))
                            }catch(e:Exception){
                                error=e.message ?: "Unable to open selected resident."
                            }finally{switchingId=0}
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun SupportVendorPreview(device: String, onClose: () -> Unit) {
    val scope=rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("Home") }
    var vendors by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val vendor=selected
    if(vendor != null) {
        Text("SUPPORT MODE · Read only",color=ClubhouseCyan)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={selected=null;tab="Home"}) { Text("Switch Vendor") }
            OutlinedButton(onClick=onClose) { Text("Return to Aspen") }
        }
        listOf(listOf("Home","Events","Account"),listOf("Jobs Submitted","Service Requests")).forEach { group ->
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                group.forEach { item -> FilterChip(selected=tab==item,onClick={tab=item},label={Text(item)}) }
            }
        }
        Text(vendor.optString("company_name"),style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        val image=vendor.optString("logo_url","").takeUnless{it=="null"}.orEmpty()
        if(image.isNotBlank()) coil.compose.AsyncImage(model=image,contentDescription="Vendor image",modifier=Modifier.fillMaxWidth().height(180.dp),contentScale=androidx.compose.ui.layout.ContentScale.Fit)
        when(tab) {
            "Home" -> {
                Text(vendor.optString("description",""))
                Text("New service requests: "+vendor.optInt("new_request_count"))
                Text("Completed projects: "+vendor.optInt("project_count"))
            }
            "Events" -> {
                Text("Community Events",style=MaterialTheme.typography.titleLarge)
                val communities=vendor.optJSONArray("communities") ?: JSONArray()
                for(i in 0 until communities.length()) Text(communities.getJSONObject(i).optString("name"))
                Text("Live event details are not available in this support preview.")
            }
            "Jobs Submitted" -> {
                Text("Approved completed projects: "+vendor.optInt("project_count"))
                Text("Customer details and editing are disabled in this preview.")
            }
            "Service Requests" -> {
                Text("Total requests: "+vendor.optInt("request_count"))
                Text("New requests: "+vendor.optInt("new_request_count"))
                Text("Customer details and request actions are disabled in this preview.")
            }
            else -> {
        Text("Account Info",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        listOf("Account Type" to "Vendor","Vendor ID" to vendor.optString("id"),"Company" to vendor.optString("company_name"),"Contact Name" to vendor.optString("contact_name","Not set"),"Service" to vendor.optString("category").replace('_',' ')).forEach { (label,value) ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) { Text(label,color=ClubhouseCyan);Text(value.takeUnless{it=="null"} ?: "Not set") }
        }
        Text("Your Community Partnerships",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        val communities=vendor.optJSONArray("communities") ?: JSONArray()
        if(communities.length()==0) Text("No active community partnerships.")
        for(i in 0 until communities.length()) {
            val c=communities.getJSONObject(i)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(c.optString("name"),color=ClubhouseCyan)
                Text(listOf(c.optString("city"),c.optString("state")).filter{it.isNotBlank() && it!="null"}.joinToString(", "))
            }
        }
            }
        }
    } else {
        Text("Inspect vendor account information and partnerships without changing your login.")
        OutlinedTextField(query,{query=it},label={Text("Company, contact name, phone or ID")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Button(enabled=!busy && query.trim().length>=2,onClick={
            scope.launch {
                busy=true;error="";vendors=emptyList()
                try {
                    val rows=ClubhouseApi.searchSupportVendors(device,query.trim()).getJSONArray("vendors")
                    vendors=(0 until rows.length()).map{rows.getJSONObject(it)}
                    if(vendors.isEmpty()) error="No vendors matched that search."
                } catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:Exception){error=e.message ?: "Unable to search vendors."}
                finally{busy=false}
            }
        }) { Text("Search vendors") }
        if(busy) CircularProgressIndicator()
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        vendors.forEach { v ->
            InfoCard(v.optString("company_name"),"Vendor ID: "+v.optString("id")+" · "+(v.optJSONArray("communities")?.length() ?: 0)+" partnerships","View vendor") { tab="Home";selected=v }
        }
    }
}
