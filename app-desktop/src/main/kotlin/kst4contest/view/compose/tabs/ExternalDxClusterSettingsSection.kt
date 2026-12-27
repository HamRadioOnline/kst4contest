package kst4contest.view.compose.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kst4contest.service.dxcluster.DxClusterProfile
import kst4contest.service.dxcluster.DxClusterSettings
import kst4contest.view.compose.Form
import kst4contest.view.i18n.LocalStrings
import java.util.UUID

@Composable
internal fun ExternalDxClusterSettingsSection(state: NotificationTabState) {
    val strings = LocalStrings.current
    val settings = state.externalDxClusterSettings
    val current = settings.activeProfile
    var choose by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DxClusterProfile?>(null) }

    fun replace(
        enabled: Boolean = settings.isEnabled,
        forward: Boolean = settings.isForwardToLoggers,
        reconnect: Boolean = settings.isReconnect,
        active: String = settings.activeId,
        profiles: List<DxClusterProfile> = settings.profiles,
    ) {
        state.externalDxClusterSettings = DxClusterSettings(enabled, forward, reconnect, active, profiles)
    }

    Form.section(strings.externalClusterTitle) {
        Form.check(strings.externalClusterEnable, settings.isEnabled) { replace(enabled = it) }
        Form.check(strings.externalClusterForward, settings.isForwardToLoggers) { replace(forward = it) }
        Form.check(strings.externalClusterReconnect, settings.isReconnect) { replace(reconnect = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                OutlinedButton(onClick = { choose = true }) {
                    Text(current?.toString() ?: strings.externalClusterSelect)
                }
                DropdownMenu(expanded = choose, onDismissRequest = { choose = false }) {
                    settings.profiles.forEach { profile ->
                        DropdownMenuItem(text = { Text(profile.toString()) }, onClick = {
                            choose = false
                            replace(active = profile.id)
                        })
                    }
                }
            }
            TextButton(onClick = { editing = null; edit = true }) { Text(strings.externalClusterAdd) }
            TextButton(enabled = current != null, onClick = { editing = current; edit = true }) {
                Text(strings.externalClusterEdit)
            }
            TextButton(enabled = current != null, onClick = {
                val next = settings.profiles.filterNot { it.id == current?.id }
                replace(active = next.firstOrNull()?.id.orEmpty(), profiles = next)
            }) { Text(strings.externalClusterRemove) }
        }
        Text(strings.externalClusterTelnetWarning)
    }

    if (edit) {
        ProfileEditor(editing, state.externalClusterDefaultCallsign, onClose = { edit = false }) { profile ->
            val profiles = settings.profiles.filterNot { it.id == profile.id } + profile
            replace(active = profile.id, profiles = profiles)
            edit = false
        }
    }
}

@Composable
private fun ProfileEditor(existing: DxClusterProfile?, defaultCall: String, onClose: () -> Unit,
                          onSave: (DxClusterProfile) -> Unit) {
    val strings = LocalStrings.current
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var host by remember { mutableStateOf(existing?.host.orEmpty()) }
    var port by remember { mutableStateOf(existing?.port?.toString() ?: "7300") }
    var login by remember { mutableStateOf(existing?.login ?: defaultCall) }
    var password by remember { mutableStateOf(existing?.password.orEmpty()) }
    var rememberPassword by remember { mutableStateOf(existing?.isRememberPassword ?: false) }
    var templates by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(strings.externalClusterTitle) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box {
                    OutlinedButton(onClick = { templates = true }) { Text(strings.externalClusterTemplates) }
                    DropdownMenu(expanded = templates, onDismissRequest = { templates = false }) {
                        DxClusterProfile.directoryTemplates().forEach { template ->
                            DropdownMenuItem(text = { Text(template.toString()) }, onClick = {
                                templates = false
                                name = template.name
                                host = template.host
                                port = template.port.toString()
                                password = ""
                                rememberPassword = false
                            })
                        }
                    }
                }
                Text(strings.externalClusterTemplateHint)
                OutlinedTextField(name, { name = it }, label = { Text(strings.externalClusterName) }, singleLine = true)
                OutlinedTextField(host, {
                    if (host != it) { password = ""; rememberPassword = false }
                    host = it
                }, label = { Text(strings.externalClusterHost) }, singleLine = true)
                OutlinedTextField(port, {
                    if (port != it) { password = ""; rememberPassword = false }
                    port = it
                }, label = { Text(strings.externalClusterPort) }, singleLine = true)
                OutlinedTextField(login, { login = it }, label = { Text(strings.externalClusterLogin) }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text(strings.externalClusterPassword) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                Form.check(strings.externalClusterRemember, rememberPassword) { rememberPassword = it }
                Text(strings.externalClusterTelnetWarning)
                if (invalid) Text(strings.externalClusterInvalidProfile)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    val profile = DxClusterProfile(existing?.id ?: UUID.randomUUID().toString(),
                        name, host, port.trim().toInt(), login, password, rememberPassword)
                    if (!profile.isConfigured) invalid = true else onSave(profile)
                } catch (_: IllegalArgumentException) {
                    invalid = true
                }
            }) { Text(strings.dialogOk) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(strings.dialogCancel) } },
    )
}
