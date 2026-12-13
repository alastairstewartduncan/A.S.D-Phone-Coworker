package com.asd.coworker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asd.coworker.ui.MeetingScreen
import com.asd.coworker.ui.BrandScreen
import com.asd.coworker.ui.VoiceModeScreen
import com.asd.coworker.ui.MonitorScreen
import com.asd.coworker.ui.BrandTheme
import com.asd.coworker.ui.TemplatesScreen
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.asd.coworker.ui.AgentEditScreen
import com.asd.coworker.ui.AgentsScreen
import com.asd.coworker.ui.ProjectScreen
import com.asd.coworker.ui.SkillEditScreen
import com.asd.coworker.ui.ProjectsScreen
import com.asd.coworker.ui.SchedulesScreen
import com.asd.coworker.ui.SettingsScreen
import com.asd.coworker.ui.WorkflowEditScreen
import com.asd.coworker.ui.WorkflowsScreen

class MainActivity : FragmentActivity() {
    private val locked = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            CoworkerTheme {
                if (locked.value) LockScreen(onUnlock = { promptUnlock() }) else AppNav()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (app.lockEnabled && System.currentTimeMillis() - app.lastUnlock > 60_000) {
            locked.value = true
            promptUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!locked.value) app.lastUnlock = System.currentTimeMillis()
    }

    private fun promptUnlock() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                app.lastUnlock = System.currentTimeMillis()
                locked.value = false
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock A.S.D Coworker")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { locked.value = false }
    }

    /** Quick Settings tile and share sheet arrive here. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when {
            intent.getBooleanExtra("voice_mode", false) || intent.getStringExtra("voice_mode") == "true" -> app.openRoute.value = "voice"
            intent.getBooleanExtra(EXTRA_VOICE_CHAT, false) -> lifecycleScope.launch {
                app.navRequests.value = NavRequest(app.newChat(), voice = true)
            }
            intent.getStringExtra(EXTRA_WIDGET) != null -> {
                val action = intent.getStringExtra(EXTRA_WIDGET).orEmpty()
                lifecycleScope.launch {
                    val id = app.newChat()
                    if (action == "meeting") {
                        val name = "Meeting " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(java.util.Date())
                        app.db.projects().get(id)?.let { app.db.projects().update(it.copy(name = name)) }
                        app.navRequests.value = NavRequest(id, record = true)
                    } else app.navRequests.value = NavRequest(id, start = action)
                }
            }
            intent.getLongExtra(EXTRA_OPEN_MEETING, -1L) > 0 -> {
                app.navRequests.value = NavRequest(intent.getLongExtra(EXTRA_OPEN_MEETING, -1L), record = true)
            }
            intent.getLongExtra(EXTRA_OPEN_PROJECT, -1L) > 0 -> {
                app.navRequests.value = NavRequest(intent.getLongExtra(EXTRA_OPEN_PROJECT, -1L))
            }
        }
        intent.removeExtra(EXTRA_VOICE_CHAT)
        intent.removeExtra(EXTRA_WIDGET)
        intent.removeExtra(EXTRA_OPEN_PROJECT)
        intent.removeExtra(EXTRA_OPEN_MEETING)
    }

    companion object {
        const val EXTRA_VOICE_CHAT = "voice_chat"
        /** From the quick-actions widget: "photo", "type" or "meeting". */
        const val EXTRA_WIDGET = "widget_action"
        const val EXTRA_OPEN_PROJECT = "open_project"
        const val EXTRA_OPEN_MEETING = "open_meeting"
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(48.dp))
            Text("A.S.D Coworker is locked", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            Button(onClick = onUnlock) { Text("Unlock") }
        }
    }
}

@Composable
fun CoworkerTheme(content: @Composable () -> Unit) = BrandTheme(content)

@Composable
private fun AppNav() {
    val nav = rememberNavController()
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    NotificationPermissionRequest()

    val request by app.navRequests.collectAsState()
    LaunchedEffect(request) {
        request?.let { r ->
            nav.navigate("project/${r.projectId}?voice=${r.voice}&start=${r.start}") { launchSingleTop = true }
            if (r.record) nav.navigate("meeting/${r.projectId}")
            app.navRequests.value = null
        }
    }

    com.asd.coworker.ui.CrashPrompt()
    val route by app.openRoute.collectAsState()
    LaunchedEffect(route) {
        route?.let { r ->
            app.openRoute.value = null
            if (r == "research") {
                // A new chat with the Researcher agent.
                val id = app.newChat()
                val agentId = com.asd.coworker.templates.Library.addAgent(app, com.asd.coworker.templates.BuildTeam.researcher)
                app.db.projects().get(id)?.let { app.db.projects().update(it.copy(agentId = agentId, name = "Research")) }
                app.navRequests.value = NavRequest(id)
            } else nav.navigate(r) { launchSingleTop = true }
        }
    }

    NavHost(navController = nav, startDestination = "projects") {
        composable("brands") { BrandScreen(onBack = { nav.popBackStack() }) }
        composable("voice") { VoiceModeScreen(onBack = { nav.popBackStack() }) }
        composable("projects") {
            ProjectsScreen(
                onOpen = { nav.navigate("project/$it") },
                onSettings = { nav.navigate("settings") },
                onSchedules = { nav.navigate("schedules") },
                onWorkflows = { nav.navigate("workflows") },
                onAgents = { nav.navigate("agents") },
                onNewChat = { scope.launch { nav.navigate("project/${app.newChat()}") } },
                onTemplates = { nav.navigate("templates") },
                onVoiceChat = { scope.launch { nav.navigate("project/${app.newChat()}?voice=true") } },
                onRecordMeeting = { projectId ->
                    scope.launch {
                        val id = projectId ?: app.newChat()
                        nav.navigate("project/$id")
                        nav.navigate("meeting/$id")
                    }
                },
            )
        }
        composable("templates") {
            TemplatesScreen(
                onBack = { nav.popBackStack() },
                onOpened = { id -> nav.navigate("project/$id") { popUpTo("projects") } },
            )
        }
        composable("agents") {
            AgentsScreen(
                onBack = { nav.popBackStack() },
                onEditAgent = { nav.navigate("agent/$it") },
                onEditSkill = { nav.navigate("skill/$it") },
            )
        }
        composable("agent/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            AgentEditScreen(agentId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable("skill/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            SkillEditScreen(skillId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable("workflows") {
            WorkflowsScreen(onBack = { nav.popBackStack() }, onEdit = { nav.navigate("workflow/$it") })
        }
        composable(
            "workflow/{id}",
            arguments = listOf(navArgument("id") { type = NavType.LongType }),
        ) { entry ->
            WorkflowEditScreen(workflowId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable(
            "project/{id}?voice={voice}&start={start}",
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
                navArgument("voice") { type = NavType.BoolType; defaultValue = false },
                navArgument("start") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val id = entry.arguments?.getLong("id") ?: 0L
            ProjectScreen(
                projectId = id,
                onBack = { nav.popBackStack() },
                onRecord = { nav.navigate("meeting/$id") },
                onMonitor = { nav.navigate("monitor/$id") },
                onCaptions = { nav.navigate("captions/$id") },
                startVoice = entry.arguments?.getBoolean("voice") ?: false,
                startAction = entry.arguments?.getString("start").orEmpty(),
            )
        }
        composable("captions/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            com.asd.coworker.ui.CaptionsScreen(projectId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable("monitor/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            MonitorScreen(projectId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable("meeting/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            MeetingScreen(projectId = entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
        }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
        composable("schedules") { SchedulesScreen(onBack = { nav.popBackStack() }) }
    }
}

@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
