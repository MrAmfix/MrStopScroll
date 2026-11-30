package com.mramfix.stopscroll

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP

internal enum class VideoApp(val label: String, vararg val packages: String) {
    YOUTUBE("YouTube Shorts", "com.google.android.youtube"),
    INSTAGRAM("Instagram Reels", "com.instagram.android"),
    TIKTOK("TikTok", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
    X("X", "com.twitter.android");

    companion object {
        fun fromPackage(packageName: CharSequence?): VideoApp? =
            entries.firstOrNull { packageName?.toString() in it.packages }
    }
}

internal object ShortFeedDetector {
    private val shorts = setOf("reel_recycler", "reel_recycler_view", "reel_player_page_container", "shorts_container")
    private val reels = setOf("clips_viewer_view_pager", "clips_viewer_container", "clips_recycler_view")
    private val tiktokFeed = setOf("feed_view_pager", "for_you_feed", "fyp_container")
    private val immersiveVideo = setOf("immersive_video_viewer", "immersive_video_pager", "vertical_video_pager")
    private val xPlayer = setOf("video_player", "video_player_view", "video_view", "media_player_view")
    private val liveOrPhoto = setOf("live_player", "live_player_view", "live_stream_player", "photo_mode_pager")
    private val pauseLabels = setOf("pause", "pause video", "пауза", "приостановить", "приостановить видео")
    private val playLabels = setOf("play", "play video", "воспроизвести", "воспроизвести видео")

    data class PlaybackControl(val node: AccessibilityNodeInfo, val paused: Boolean)

    fun playbackControl(root: AccessibilityNodeInfo): PlaybackControl? {
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 800) {
            val node = pending.removeLast()
            if (!node.isVisibleToUser && node !== root) continue
            if (node.isClickable && node.isEnabled) {
                val label = (node.contentDescription ?: node.text)?.toString()?.trim()?.lowercase()
                if (label in pauseLabels) return PlaybackControl(node, paused = false)
                if (label in playLabels) return PlaybackControl(node, paused = true)
            }
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(pending::addLast)
        }
        return null
    }

    fun isShortFeed(root: AccessibilityNodeInfo, app: VideoApp, window: Rect): Boolean {
        if (window.isEmpty) return false
        var feed = false
        var excluded = false
        var verticalPager = false
        var verticalScroll = false
        var video = false
        var xVideoTab = false
        var xVideoSurface = false
        var homeTabs = false
        var forYou = false
        var following = false

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        val bounds = Rect()
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 800) {
            val node = pending.removeLast()
            if (!node.isVisibleToUser && node !== root) continue

            val id = node.viewIdResourceName?.substringAfter(":id/")
            node.getBoundsInScreen(bounds)
            val large = bounds.intersect(window) &&
                bounds.width() >= window.width() * 0.6 &&
                bounds.height() >= window.height() * 0.55

            when (app) {
                VideoApp.YOUTUBE -> feed = feed || large && id in shorts
                VideoApp.INSTAGRAM -> feed = feed || large && id in reels
                VideoApp.TIKTOK -> {
                    feed = feed || large && id in tiktokFeed
                    excluded = excluded || large && id in liveOrPhoto
                    if (large) {
                        val type = node.className?.toString().orEmpty()
                        video = video || type.endsWith("SurfaceView") || type.endsWith("TextureView")
                        verticalPager = verticalPager || isVerticalPager(node)
                    } else {
                        val label = (node.contentDescription ?: node.text)?.toString()
                        forYou = forYou || label in setOf("For You", "Рекомендации", "Для вас")
                        following = following || label in setOf("Following", "Подписки")
                        homeTabs = homeTabs || node.isSelected && label in setOf("Home", "Главная")
                    }
                }
                VideoApp.X -> {
                    feed = feed || large && id in immersiveVideo
                    excluded = excluded || large && id in liveOrPhoto
                    if (large) {
                        // X exposes these Compose tags as unqualified resource IDs.
                        xVideoTab = xVideoTab || id == "VideoTab"
                        xVideoSurface = xVideoSurface || id == "ImmersiveVideo"
                        verticalScroll = verticalScroll || hasVerticalScroll(node)
                        verticalPager = verticalPager || isVerticalPager(node)
                        val type = node.className?.toString().orEmpty()
                        video = video || id in xPlayer ||
                            type.endsWith("SurfaceView") || type.endsWith("TextureView")
                    }
                }
            }

            if (feed && (app == VideoApp.YOUTUBE || app == VideoApp.INSTAGRAM)) return true
            for (i in node.childCount - 1 downTo 0) {
                node.getChild(i)?.let(pending::addLast)
            }
        }
        return when (app) {
            VideoApp.YOUTUBE, VideoApp.INSTAGRAM -> feed
            VideoApp.TIKTOK -> !excluded && (feed || video && verticalPager && (homeTabs || forYou && following))
            VideoApp.X -> !excluded && (feed ||
                xVideoTab && xVideoSurface && verticalScroll ||
                video && verticalPager && window.height() > window.width())
        }
    }

    private fun isVerticalPager(node: AccessibilityNodeInfo): Boolean {
        val type = node.className?.toString().orEmpty()
        return type.contains("Pager", ignoreCase = true) && hasVerticalScroll(node)
    }

    private fun hasVerticalScroll(node: AccessibilityNodeInfo): Boolean =
        node.actionList.any { it == ACTION_SCROLL_UP || it == ACTION_SCROLL_DOWN }
}
