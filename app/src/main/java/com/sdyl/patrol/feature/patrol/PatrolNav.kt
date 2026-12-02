package com.sdyl.patrol.feature.patrol

import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.sdyl.patrol.ui.PageEnter

object PatrolRoutes {
    const val TASKS = "tasks"
    const val TASK = "task/{tableNo}"
    const val AREA = "area/{tableNo}/{areaId}"
    const val SIMPLIFIED = "simplified/{tableNo}"

    fun task(tableNo: String) = "task/${Uri.encode(tableNo)}"
    fun area(tableNo: String, areaId: String) = "area/${Uri.encode(tableNo)}/${Uri.encode(areaId)}"
    fun simplified(tableNo: String) = "simplified/${Uri.encode(tableNo)}"
}

/**
 * 页面切换的「防误触闸门」。
 *
 * 用户反馈：
 *  - 点开任务后立刻手势返回，界面已经显示任务列表，但再点中间位置会进到刚点开的任务/巡检点；
 *  - 用左上角返回按钮快速连点时，有时点了没反应。
 *
 * 根因是 `NavHost` 默认的 fadeIn/fadeOut 各 700ms：转场期间**被 pop 掉的页面仍在
 * composition 里、且画在新页面之上**，点击会落在那个"看不见但还在"的旧页面上
 * （于是点穿到更深一层），而新页面的按钮反而收不到事件（于是"点了没效果"）。
 *
 * 这里做两件事：
 *  1. NavHost 的四个转场全部关掉（[EnterTransition.None] / [ExitTransition.None]），
 *     页面立即切换，不再存在「旧页面盖在新页面上」的窗口期；
 *  2. 再加一道 400ms 的时间闸门，挡住「双击卡片进两层」「连点返回退两层」。
 */
private class NavGate {
    private var lastAt = 0L

    fun allow(windowMillis: Long = 400L): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < windowMillis) return false
        lastAt = now
        return true
    }
}

@Composable
fun PatrolNav(navController: NavHostController = rememberNavController()) {
    val gate = remember { NavGate() }

    NavHost(
        navController = navController,
        startDestination = PatrolRoutes.TASKS,
        // 关掉默认的 700ms 淡入淡出：旧页面会盖在新页面之上接收点击（用户反馈的穿层问题）
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable(PatrolRoutes.TASKS) {
            PageEnter {
            TaskListScreen(
                onOpenTask = { task ->
                    task.tableNo?.takeIf { it.isNotBlank() }?.let { tableNo ->
                        if (!gate.allow()) return@let
                        // 只在「当前确实停在任务列表」时才跳，挡住双击进两层
                        val route = navController.currentBackStackEntry?.destination?.route
                        if (route != PatrolRoutes.TASKS) return@let
                        // 用户 m08985 第 3 条：开了「简化巡检」就直接进一页填时间的表单
                        if (com.sdyl.patrol.Graph.session.simplifiedPatrol) {
                            navController.navigate(PatrolRoutes.simplified(tableNo))
                        } else {
                            navController.navigate(PatrolRoutes.task(tableNo))
                        }
                    }
                },
            )
            }
        }
        composable(PatrolRoutes.SIMPLIFIED) { entry ->
            val tableNo = Uri.decode(entry.arguments?.getString("tableNo").orEmpty())
            PageEnter {
                SimplifiedPatrolScreen(
                    tableNo = tableNo,
                    onBack = back@{
                        if (!gate.allow()) return@back
                        navController.popBackStack()
                    },
                )
            }
        }
        composable(PatrolRoutes.TASK) { entry ->
            val tableNo = Uri.decode(entry.arguments?.getString("tableNo").orEmpty())
            PageEnter {
                TaskDetailScreen(
                    tableNo = tableNo,
                    onBack = back@{
                        if (!gate.allow()) return@back
                        navController.popBackStack()
                    },
                    onOpenArea = open@ { areaId ->
                        if (!gate.allow()) return@open
                        val route = navController.currentBackStackEntry?.destination?.route
                        if (route != PatrolRoutes.TASK) return@open
                        navController.navigate(PatrolRoutes.area(tableNo, areaId))
                    },
                )
            }
        }
        composable(PatrolRoutes.AREA) { entry ->
            val tableNo = Uri.decode(entry.arguments?.getString("tableNo").orEmpty())
            val areaId = Uri.decode(entry.arguments?.getString("areaId").orEmpty())
            PageEnter {
                AreaWorkScreen(
                    tableNo = tableNo,
                    areaId = areaId,
                    onBack = back@{
                        if (!gate.allow()) return@back
                        navController.popBackStack()
                    },
                )
            }
        }
    }
}
