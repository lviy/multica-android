package io.github.lviy.multica.webview

import java.util.Locale
import kotlin.math.max

data class ViewportScaleSpec(
    val isNative: Boolean,
    val logicalWidthPx: Int,
    val scale: Float,
    val maxScale: Float,
    val pinchZoomEnabled: Boolean,
    val viewportContent: String,
)

/**
 * Pure Kotlin layout-viewport scaling engine.
 *
 * Computes exact Chromium viewport scale from the WebView's actual dp width and the target
 * desktop logical width (e.g. 1280px in landscape, above Multica's 768px mobile breakpoint),
 * and generates an idempotent JS snippet with a MutationObserver guard + resize dispatch.
 */
object ViewportScaleEngine {

    const val NATIVE_LOGICAL_WIDTH = 0
    const val DEFAULT_LANDSCAPE_LOGICAL_WIDTH = 1280
    const val DEFAULT_PORTRAIT_LOGICAL_WIDTH = 960
    const val MIN_LOGICAL_WIDTH = 640
    const val MAX_LOGICAL_WIDTH = 1920

    private const val MIN_SCALE = 0.25f
    private const val MAX_SCALE = 3.0f

    fun compute(
        webViewWidthDp: Float,
        logicalWidthPx: Int,
        pinchZoomEnabled: Boolean,
    ): ViewportScaleSpec {
        if (logicalWidthPx <= NATIVE_LOGICAL_WIDTH || !webViewWidthDp.isFinite() || webViewWidthDp <= 0f) {
            val maxScale = if (pinchZoomEnabled) MAX_SCALE else 1.0f
            val userScalable = if (pinchZoomEnabled) "yes" else "no"
            val content = buildString {
                append("width=device-width, initial-scale=1.0, minimum-scale=1.0, ")
                append("maximum-scale=").append(formatScale(maxScale))
                append(", user-scalable=").append(userScalable)
                append(", viewport-fit=cover")
            }
            return ViewportScaleSpec(
                isNative = true,
                logicalWidthPx = NATIVE_LOGICAL_WIDTH,
                scale = 1.0f,
                maxScale = maxScale,
                pinchZoomEnabled = pinchZoomEnabled,
                viewportContent = content,
            )
        }

        val clampedLogicalWidth = logicalWidthPx.coerceIn(MIN_LOGICAL_WIDTH, MAX_LOGICAL_WIDTH)
        val computedScale = (webViewWidthDp / clampedLogicalWidth.toFloat()).coerceIn(MIN_SCALE, MAX_SCALE)
        val maxScale = if (pinchZoomEnabled) max(computedScale * 3.0f, MAX_SCALE) else computedScale
        val userScalable = if (pinchZoomEnabled) "yes" else "no"
        val scaleStr = formatScale(computedScale)
        val maxScaleStr = formatScale(maxScale)

        val content = "width=$clampedLogicalWidth, initial-scale=$scaleStr, " +
            "minimum-scale=$scaleStr, maximum-scale=$maxScaleStr, " +
            "user-scalable=$userScalable, viewport-fit=cover"

        return ViewportScaleSpec(
            isNative = false,
            logicalWidthPx = clampedLogicalWidth,
            scale = computedScale,
            maxScale = maxScale,
            pinchZoomEnabled = pinchZoomEnabled,
            viewportContent = content,
        )
    }

    fun buildInjectionScript(spec: ViewportScaleSpec): String {
        val escaped = escapeJsSingleQuoted(spec.viewportContent)
        return """
            (function() {
              try {
                var target = '$escaped';
                window.__multicaViewportTarget = target;
                function applyViewport() {
                  var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                  if (!head) return;
                  var meta = document.querySelector('meta[name="viewport"]');
                  if (!meta) {
                    meta = document.createElement('meta');
                    meta.setAttribute('name', 'viewport');
                    head.appendChild(meta);
                  }
                  if (meta.getAttribute('content') !== window.__multicaViewportTarget) {
                    meta.setAttribute('content', window.__multicaViewportTarget);
                  }
                }
                applyViewport();
                if (!window.__multicaViewportObserver && typeof MutationObserver !== 'undefined') {
                  var headNode = document.head || document.documentElement;
                  if (headNode) {
                    var observer = new MutationObserver(function() {
                      if (window.__multicaViewportApplying) return;
                      window.__multicaViewportApplying = true;
                      try {
                        applyViewport();
                      } finally {
                        window.__multicaViewportApplying = false;
                      }
                    });
                    observer.observe(headNode, {
                      childList: true,
                      subtree: true,
                      attributes: true,
                      attributeFilter: ['content']
                    });
                    window.__multicaViewportObserver = observer;
                  }
                }
                window.dispatchEvent(new Event('resize'));
              } catch (e) {}
            })();
        """.trimIndent()
    }

    internal fun escapeJsSingleQuoted(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> append(ch)
            }
        }
    }

    private fun formatScale(value: Float): String =
        String.format(Locale.US, "%.4f", value)
}
