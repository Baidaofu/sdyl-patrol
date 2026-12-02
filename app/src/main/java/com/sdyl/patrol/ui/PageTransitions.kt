package com.sdyl.patrol.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 页面进入时的轻量淡入（不参与导航转场）。
 *
 * 背景（用户反馈）：NavHost 默认的 700ms 淡入淡出会让**被 pop 掉的页面**在淡出期间
 * 仍停留在上层接收点击（点穿到更深一层、返回按钮没反应），所以我们把导航转场关成了
 * 瞬时切换。但瞬时切换又显得生硬。
 *
 * 这里只给「新进来的页面」做 160ms 的淡入 + 轻微上浮：
 *  - 同一时刻只有当前这一个页面在 composition 里，不存在盖住别人的问题；
 *  - 输入从一开始就落在当前页面上（[graphicsLayer] 只影响绘制，不影响命中测试），
 *    所以既柔和又不会误触。
 */
@Composable
fun PageEnter(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val alpha = remember { Animatable(0.35f) }
    val rise = remember { Animatable(10f) }
    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(durationMillis = 160, easing = FastOutSlowInEasing)) }
        launch { rise.animateTo(0f, tween(durationMillis = 160, easing = FastOutSlowInEasing)) }
    }
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha.value
                translationY = rise.value.dp.toPx()
            },
    ) {
        content()
    }
}
