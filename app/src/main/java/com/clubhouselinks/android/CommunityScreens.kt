package com.clubhouselinks.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.displayName(): String =
    optString("company_name").ifBlank { optString("name","Local provider") }

@Composable
fun EventsScreen(session: AccountSession, navigate: (String)->Unit, readOnly: Boolean = false) {
    if(session.isResident) {
        ResidentParityEvents(session, readOnly=readOnly)
    } else if(session.isVendor) {
        GuestDemoEvents(navigate, session.vendorId)
    } else {
        GuestDemoEvents(navigate)

    }
}

@Composable
fun ServicesScreen(session: AccountSession, navigate: (String)->Unit, readOnly: Boolean = false) {
    var vendors by remember(session.residentId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var error by remember(session.residentId) { mutableStateOf("") }
    var busy by remember(session.residentId) { mutableStateOf(false) }
    var selectedVendor by remember { mutableStateOf<JSONObject?>(null) }
    var selectedService by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var submitError by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    fun refresh(){
        if(!session.isResident || busy)return
        scope.launch{
            busy=true;error=""
            try{
                val response=ClubhouseApi.residentVendors(session.residentId)
                val arr=response.optJSONArray("vendors") ?: JSONArray()
                vendors=(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}
            }catch(e:Exception){error=e.message?:"Unable to load vendors"}
            finally{busy=false}
        }
    }
    LaunchedEffect(session.residentId){ if(session.isResident)refresh() }
    ContentColumn {
        Text("Local services",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Find participating vendors and request help in your community.")
        if(!session.isResident) InfoCard("Join your community","Verify your resident account to see neighborhood providers and submit service requests.","Create Account"){navigate("Account")}
        else {
            OutlinedButton(onClick={ refresh() },enabled=!busy){ Text(if(busy)"Loading…" else "Refresh directory") }
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
            if(!busy && error.isBlank() && vendors.isEmpty()) Text("No providers found for your neighborhood.")
            vendors.forEach { vendor->
                val label=vendor.displayName()
                val category=vendor.optString("category",vendor.optString("description"))
                val categoryLabel=if(category.equals("food_truck",ignoreCase=true)) "Food Trucks" else category
                if (readOnly) {
                    InfoCard(label,categoryLabel,"View provider") { selectedVendor=vendor;selectedService=categoryLabel }
                } else {
                    InfoCard(label,categoryLabel,"Request service") { selectedVendor=vendor;selectedService=category;message="";submitError="" }
                }
            }
        }
        selectedVendor?.let { vendor ->
            HorizontalDivider()
            Text("Request service from ${vendor.displayName()}",style=MaterialTheme.typography.titleMedium)
            if (readOnly) {
                Text("Read-only resident view: submitting service requests is disabled.",
                    color=ClubhouseCyan)
                OutlinedButton(onClick={selectedVendor=null}) { Text("Close") }
            } else {
            OutlinedTextField(selectedService,{selectedService=it},Modifier.fillMaxWidth(),label={Text("Service")})
            OutlinedTextField(message,{message=it},Modifier.fillMaxWidth(),label={Text(if(selectedService.equals("Food Trucks",ignoreCase=true)) "Describe your event" else "Describe the work")},minLines=3)
            if(submitError.isNotBlank()) Text(submitError,color=MaterialTheme.colorScheme.error)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                OutlinedButton(onClick={selectedVendor=null}){Text("Cancel")}
                Button(enabled=!submitting && message.isNotBlank() && selectedService.isNotBlank(),onClick={
                    scope.launch {
                        submitting=true;submitError=""
                        try {
                            val result=ClubhouseApi.sendResidentRequest(session.residentId,
                                JSONObject().put("vendor_id",vendor.optInt("id")).put("service",if(selectedService.equals("Food Trucks",ignoreCase=true) || selectedService.equals("Food Truck",ignoreCase=true)) "food_truck" else selectedService)
                                    .put("sub_service",JSONObject.NULL).put("message",message.trim()))
                            if(result.optBoolean("success",false)){
                                selectedVendor=null;message="";submitError="Request submitted. Check with the vendor for next steps."
                            }else submitError=result.optString("error","Request was not accepted")
                        }catch(e:Exception){submitError=e.message?:"Could not submit request"}
                        finally{submitting=false}
                    }
                }) { Text(if(submitting)"Submitting…" else "Submit request") }
            }
            }
        }
    }
}

@Composable
fun RequestsScreen(session: AccountSession, navigate: (String)->Unit, readOnly: Boolean = false) {
    if(session.isVendor) {
        VendorInbox(session)
    } else {
        ContentColumn {
            Text("Service requests",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
            if(session.isResident) {
                if (readOnly) {
                    Text("Read-only view of this resident's request history.",color=ClubhouseCyan)
                    InfoCard("Neighborhood vendors","Browse service providers in this community.",
                        "View providers") { navigate("Services") }
                } else {
                InfoCard("Need a contractor?","Browse your neighborhood vendor directory and describe your project.","Browse vendors"){navigate("Services")}
                }
                ResidentRequestHistory(session)
            } else InfoCard("Create Account","Please verify your account to send service requests.","Create Account"){navigate("Account")}
        }
    }
}


@Composable
private fun GuestDemoEvents(navigate: (String) -> Unit, vendorId: Int = 0) {
    var showingSamples by remember(vendorId) { mutableStateOf(false) }
    var events by remember(vendorId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(retry, vendorId) {
        loading = true
        error = ""
        try {
            showingSamples = false
            var rows = (if(vendorId > 0) ClubhouseApi.vendorPublicEvents(vendorId) else ClubhouseApi.demoEvents()).getJSONArray("events")
            if(vendorId > 0 && rows.length() == 0) {
                showingSamples = true
                rows = ClubhouseApi.demoEvents().getJSONArray("events")
            }
            events = (0 until rows.length()).map { rows.getJSONObject(it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if(vendorId > 0) "Unable to load community events." else "Unable to load sample events."
        } finally {
            loading = false
        }
    }
    ContentColumn {
        Text("Community Events", style=MaterialTheme.typography.headlineLarge,
            fontWeight=FontWeight.Bold)
        Text(if(vendorId > 0 && !showingSamples) "Your community partnerships" else "Explore sample neighborhood events", color=ClubhouseCyan,
            style=MaterialTheme.typography.titleMedium)
        Text(if(vendorId > 0) { if(showingSamples) "Explore examples of neighborhood gatherings." else "Upcoming official events from the communities you serve." } else "See what your community could look like. Create an account to view your own neighborhood's events, create gatherings and RSVP.")
        if (loading) CircularProgressIndicator()
        else if (error.isNotBlank()) {
            Text(error)
            OutlinedButton(onClick={retry++}) { Text("Retry") }
        } else if (events.isEmpty()) Text("No upcoming sample events.")
        events.forEach { event ->
            Card(modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    val image = event.optString("image_url", "").takeUnless { it == "null" }.orEmpty()
                    if(image.isNotBlank()) {
                        coil.compose.AsyncImage(model=image, contentDescription=event.optString("title"),
                            modifier=Modifier.fillMaxWidth().height(200.dp),
                            contentScale=androidx.compose.ui.layout.ContentScale.Crop)
                    }
                    Text(event.optString("title"), style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold)
                    val date = runCatching {
                        java.time.OffsetDateTime.parse(event.getString("starts_at"))
                            .atZoneSameInstant(java.time.ZoneId.of("America/Chicago"))
                            .format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a"))
                    }.getOrDefault("")
                    if(date.isNotBlank()) Text(date,color=ClubhouseCyan)
                    val address=event.optString("address","").takeUnless { it=="null" }.orEmpty()
                    if(address.isNotBlank()) Text(address)
                    Text(event.optString("description"))
                    Text(if(vendorId > 0 && !showingSamples) event.optString("neighborhood_name","Official community event") else "Sample community event",color=ClubhouseCyan)
                    if(!event.isNull("maximum_attendees")) Text("Capacity: "+event.optInt("maximum_attendees"))
                }
            }
        }
        if(vendorId == 0) InfoCard("Join your neighborhood", "Create an account to participate in your own community.", "Create Account") { navigate("Account") }
    }
}
