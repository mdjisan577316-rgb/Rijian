package cn.rijian.daily

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(host: Host, demoEnabled: Boolean): UIViewController = ComposeUIViewController {
    Rijian(host = host, demoEnabled = demoEnabled, reduceMotion = platform.UIKit.UIAccessibilityIsReduceMotionEnabled())
}
