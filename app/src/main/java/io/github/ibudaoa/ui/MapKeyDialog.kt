package io.github.ibudaoa.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.ibudaoa.R
import io.github.ibudaoa.maps.MapKeys
import io.github.ibudaoa.maps.installedSigningSha1
import kotlinx.coroutines.CancellationException

private enum class CopyTarget(val label: String) {
    WEBSITE("高德开放平台网址"), PACKAGE("包名"), FINGERPRINT("发布版安全码 SHA-1"),
}

private val mapKeyGuide = listOf(
    "创建新应用" to R.drawable.amap_guide_create_app,
    "添加 Key" to R.drawable.amap_guide_add_key,
    "选择 Android 平台，填写包名和发布版安全码" to R.drawable.amap_guide_configure_key,
    "复制 Key，回手机填写" to R.drawable.amap_guide_copy_key,
)

@Composable
internal fun MapKeyDialog(
    onClose: () -> Unit,
    onSave: (String, (Boolean) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val fingerprint = remember(context) { installedSigningSha1(context) }
    var input by remember { mutableStateOf("") }
    var savedKey by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        savedKey = try {
            MapKeys.readSaved(context)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        input = savedKey.orEmpty()
        loading = false
    }
    val replacement = MapKeys.replacement(input, savedKey)
    val platformUrl = "https://console.amap.com/"
    var tutorialExpanded by remember { mutableStateOf(false) }
    var copyToast by remember { mutableStateOf<Toast?>(null) }
    DisposableEffect(Unit) {
        onDispose { copyToast?.cancel() }
    }

    fun copy(target: CopyTarget, value: String) {
        val copied = runCatching {
            val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText(target.label, value))
        }.isSuccess
        copyToast?.cancel()
        copyToast = Toast.makeText(
            context,
            if (copied) "已复制到剪贴板" else "复制失败",
            Toast.LENGTH_SHORT,
        ).also { it.show() }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("配置高德 Key") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("请在电脑浏览器打开高德开放平台，登录后申请 Android 平台 Key，再回到手机填写。")
                TextButton(onClick = { copy(CopyTarget.WEBSITE, platformUrl) }) { Text(platformUrl) }
                Text("包名")
                TextButton(onClick = { copy(CopyTarget.PACKAGE, context.packageName) }) {
                    Text(context.packageName)
                }
                Text("发布版安全码 SHA-1")
                if (fingerprint != null) {
                    TextButton(onClick = { copy(CopyTarget.FINGERPRINT, fingerprint) }) { Text(fingerprint) }
                } else {
                    Text("无法读取当前 APK 的签名 SHA-1。")
                }
                TextButton(
                    onClick = { tutorialExpanded = !tutorialExpanded },
                    modifier = Modifier.semantics { stateDescription = if (tutorialExpanded) "已展开" else "已折叠" },
                ) { Text(if (tutorialExpanded) "收起教程" else "查看教程") }
                if (tutorialExpanded) {
                    mapKeyGuide.forEach { (step, screenshot) ->
                        Text(step)
                        Image(
                            painter = painterResource(screenshot),
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; saveFailed = false },
                    enabled = !loading && !saving,
                    isError = saveFailed,
                    supportingText = if (saveFailed) {
                        { Text("高德 Key 未能保存，请重试。") }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("32 位 Android Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    replacement?.takeUnless { saving }?.let { key ->
                        saving = true
                        saveFailed = false
                        onSave(key) { success ->
                            if (success) onClose()
                            else {
                                saving = false
                                saveFailed = true
                            }
                        }
                    }
                },
                enabled = !loading && !saving && replacement != null,
            ) {
                Text(if (saving) "正在保存…" else "保存")
            }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !saving) { Text("取消") } },
    )
}
