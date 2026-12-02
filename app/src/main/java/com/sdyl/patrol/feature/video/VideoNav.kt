package com.sdyl.patrol.feature.video

import android.net.Uri
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sdyl.patrol.ui.PageEnter

object VideoRoutes {
    const val LIST = "video/list"
    const val PLAYER = "video/player/{channel}/{title}"

    fun player(channel: String, title: String): String =
        "video/player/$channel/${Uri.encode(title)}"
}

@Composable
fun VideoNav() {
    val nav = rememberNavController()
    NavHost(
        navController = nav,
        startDestination = VideoRoutes.LIST,
        // 与巡检页一致：关掉默认转场，避免旧页面在淡出期间盖住新页面接收点击
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable(VideoRoutes.LIST) {
            PageEnter {
                VideoScreen(onOpenChannel = { ch ->
                    nav.navigate(VideoRoutes.player(ch.channel, ch.name))
                })
            }
        }
        composable(
            route = VideoRoutes.PLAYER,
            arguments = listOf(
                navArgument("channel") { type = NavType.StringType },
                navArgument("title") { type = NavType.StringType },
            ),
        ) { entry ->
            PageEnter {
                VideoPlayerScreen(
                    channel = entry.arguments?.getString("channel").orEmpty(),
                    title = entry.arguments?.getString("title").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }
}
