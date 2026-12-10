package com.asd.coworker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CoworkerTheme {
                AppNav()
            }
        }
    }
}

@Composable
fun CoworkerTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun AppNav() {
    val nav = rememberNavController()
    NotificationPermissionRequest()
    NavHost(navController = nav, startDestination = "projects") {
        composable("projects") {
            ProjectsScreen(
                onOpen = { nav.navigate("project/$it") },
                onSettings = { nav.navigate("settings") },
                onSchedules = { nav.navigate("schedules") },
                onWorkflows = { nav.navigate("workflows") },
                onAgents = { nav.navigate("agents") },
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
            "project/{id}",
            arguments = listOf(navArgument("id") { type = NavType.LongType }),
        ) { entry ->
            ProjectScreen(
                projectId = entry.arguments?.getLong("id") ?: 0L,
                onBack = { nav.popBackStack() },
            )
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
