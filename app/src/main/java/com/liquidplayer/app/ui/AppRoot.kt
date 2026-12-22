package com.liquidplayer.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.liquidplayer.app.LiquidApp
import com.liquidplayer.app.Permissions
import com.liquidplayer.app.ui.components.GlassCard
import com.liquidplayer.app.ui.components.GlassPill
import com.liquidplayer.app.ui.components.LiquidBackground
import com.liquidplayer.app.ui.components.glowAndVibrateOnTap
import com.liquidplayer.app.ui.library.FolderScreen
import com.liquidplayer.app.ui.library.LibraryScreen
import com.liquidplayer.app.ui.settings.SettingsScreen
import com.liquidplayer.app.ui.vault.PrivateFolderScreen
import com.liquidplayer.app.ui.theme.LocalAccent
import com.liquidplayer.app.ui.theme.LocalReducedMotion
import com.liquidplayer.app.ui.theme.Motion
import com.liquidplayer.app.ui.theme.TextPrimary
import com.liquidplayer.app.ui.theme.TextSecondary

private const val ROUTE_VIDEO = "video"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_VAULT = "vault"

@Composable
fun AppRoot(app: LiquidApp) {
    val context = LocalContext.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var hasAccess by remember { mutableStateOf(Permissions.hasAnyAccess(context)) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        askedOnce = true
        hasAccess = Permissions.hasAnyAccess(context)
        // A system permission result does not always re-trigger, so refresh explicitly.
        if (hasAccess) {
            app.videos.refresh()
            app.videos.startObserving()
        }
        if (result.isEmpty() && !hasAccess) askedOnce = true
    }

    LaunchedEffect(hasAccess, settings.autoRefresh) {
        if (hasAccess) {
            app.videos.refresh()
            if (settings.autoRefresh) app.videos.startObserving()
        }
    }

    LiquidBackground(accentIndex = settings.accentIndex, glow = settings.amoled) {
        if (!hasAccess) {
            PermissionScreen(
                showSettingsButton = askedOnce,
                onGrant = { permissionLauncher.launch(Permissions.required()) },
                onOpenSettings = { Permissions.openAppSettings(context) },
                onRetry = { hasAccess = Permissions.hasAnyAccess(context) }
            )
        } else {
            val navController = rememberNavController()
            val reduced = LocalReducedMotion.current

            // A single library destination: the player, folder and settings screens are pushed on
            // top of it. There is no second tab, so no tab bar is drawn.
            // Ultra-fast parallax push: 160 ms enter (+8% -> 0, 0.97 -> 1), 120 ms exit (-4%, 1 -> 0.98).
            NavHost(
                navController = navController,
                startDestination = ROUTE_VIDEO,
                enterTransition = {
                    val d = Motion.duration(160, reduced)
                    fadeIn(tween(d, easing = Motion.EnterEase)) +
                        slideInHorizontally(tween(d, easing = Motion.EnterEase)) { (it * 0.08f).toInt() } +
                        scaleIn(tween(d, easing = Motion.EnterEase), initialScale = 0.97f)
                },
                exitTransition = {
                    val d = Motion.duration(120, reduced)
                    fadeOut(tween(d, easing = Motion.ExitEase)) +
                        slideOutHorizontally(tween(d, easing = Motion.ExitEase)) { -(it * 0.04f).toInt() } +
                        scaleOut(tween(d, easing = Motion.ExitEase), targetScale = 0.98f)
                },
                popEnterTransition = {
                    val d = Motion.duration(160, reduced)
                    fadeIn(tween(d, easing = Motion.EnterEase)) +
                        slideInHorizontally(tween(d, easing = Motion.EnterEase)) { -(it * 0.08f).toInt() } +
                        scaleIn(tween(d, easing = Motion.EnterEase), initialScale = 0.97f)
                },
                popExitTransition = {
                    val d = Motion.duration(120, reduced)
                    fadeOut(tween(d, easing = Motion.ExitEase)) +
                        slideOutHorizontally(tween(d, easing = Motion.ExitEase)) { (it * 0.04f).toInt() } +
                        scaleOut(tween(d, easing = Motion.ExitEase), targetScale = 0.98f)
                }
            ) {
                composable(ROUTE_VIDEO) {
                    LibraryScreen(
                        app = app,
                        onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                        onOpenVault = { navController.navigate(ROUTE_VAULT) },
                        onOpenFolder = { id -> navController.navigate("folder/$id") },
                        partialAccess = !Permissions.hasFullAccess(context),
                        onFixAccess = { permissionLauncher.launch(Permissions.required()) }
                    )
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(app = app, onBack = { navController.popBackStack() })
                }
                composable(ROUTE_VAULT) {
                    PrivateFolderScreen(app = app, onBack = { navController.popBackStack() })
                }
                composable(
                    "folder/{folderId}",
                    arguments = listOf(navArgument("folderId") { type = NavType.LongType })
                ) { backEntry ->
                    val id = backEntry.arguments?.getLong("folderId") ?: 0L
                    FolderScreen(app = app, folderId = id, onBack = { navController.popBackStack() })
                }
            }
        }
    }
}

@Composable
private fun PermissionScreen(
    showSettingsButton: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(26.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            GlassCard(Modifier.size(96.dp), shape = CircleShape, contentPadding = 0.dp) {
                Box(Modifier.fillMaxSize().background(Color.Transparent), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = LocalAccent.current.primary,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("Liquid Player", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Allow access to your videos so the library can scan them. Nothing leaves your device.",
                color = TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(26.dp))
            GlassPill(selected = true, onClick = onGrant) {
                Text(
                    "Allow video access",
                    color = Color(0xFF08080C),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            if (showSettingsButton) {
                Spacer(Modifier.height(12.dp))
                GlassPill(onClick = onOpenSettings) {
                    Text("Open app settings", color = TextPrimary, fontSize = 12.5.sp)
                }
                Spacer(Modifier.height(10.dp))
                val retryInteraction = remember { MutableInteractionSource() }
                Text(
                    "Already allowed it? Tap to re-check",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.glowAndVibrateOnTap(
                        interaction = retryInteraction,
                        onClick = onRetry,
                        cornerRadius = 10.dp,
                        pressScale = false
                    ).padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}
