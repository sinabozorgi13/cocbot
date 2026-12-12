package com.coc.autobot

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class GameScreenState {
    HOME_VILLAGE,
    FIND_MATCH_WINDOW,
    ENEMY_SCOUT,
    BATTLE_END,
    UNKNOWN
}

enum class CardRole {
    TROOP,
    HERO,
    SPELL
}

data class BarCard(
    val index: Int,
    val center: PointF,
    val role: CardRole
)

data class LootInfo(
    val gold: Int,
    val elixir: Int,
    val dark: Int
)

class AndroidVisionAnalyzer {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun detectScreenState(bitmap: Bitmap): Pair<GameScreenState, PointF?> {
        val w = bitmap.width
        val h = bitmap.height
        val image = InputImage.fromBitmap(bitmap, 0)

        val result = suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resume(null) }
        } ?: return Pair(GameScreenState.UNKNOWN, null)

        for (block in result.textBlocks) {
            val txt = block.text.lowercase()
            val box: Rect = block.boundingBox ?: continue
            val center = PointF(box.exactCenterX(), box.exactCenterY())

            // Bottom-left Attack button in Home Village
            if (txt.contains("attack") && box.left < w * 0.25 && box.top > h * 0.72) {
                return Pair(GameScreenState.HOME_VILLAGE, center)
            }
            // Find a Match button in Attack modal
            if (txt.contains("find a match") || (txt.contains("match") && box.top > h * 0.55)) {
                return Pair(GameScreenState.FIND_MATCH_WINDOW, center)
            }
            // Bottom-right Next button during opponent scouting
            if (txt.contains("next") && box.left > w * 0.72 && box.top > h * 0.62) {
                return Pair(GameScreenState.ENEMY_SCOUT, center)
            }
            // Bottom-center Return Home button at battle end
            if (txt.contains("return home") || txt.contains("return")) {
                return Pair(GameScreenState.BATTLE_END, center)
            }
        }
        return Pair(GameScreenState.UNKNOWN, null)
    }

    suspend fun readEnemyLoot(bitmap: Bitmap): LootInfo {
        val w = bitmap.width
        val h = bitmap.height
        // Top-left loot area on 16:9 / 20:9 landscape phone screens
        val cropX = (w * 0.03f).toInt().coerceAtLeast(0)
        val cropY = (h * 0.07f).toInt().coerceAtLeast(0)
        val cropW = (w * 0.22f).toInt().coerceAtMost(w - cropX)
        val cropH = (h * 0.22f).toInt().coerceAtMost(h - cropY)
        if (cropW <= 10 || cropH <= 10) return LootInfo(0, 0, 0)

        val roi = Bitmap.createBitmap(bitmap, cropX, cropY, cropW, cropH)
        val image = InputImage.fromBitmap(roi, 0)
        val visionText = suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resume(null) }
        } ?: return LootInfo(0, 0, 0)

        val rows = mutableListOf<Pair<Int, Int>>() // (yTop, numericValue)
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val digits = line.text.filter { it.isDigit() }
                val value = digits.toIntOrNull()
                val y = line.boundingBox?.top ?: 0
                if (value != null && value > 0) {
                    rows.add(Pair(y, value))
                }
            }
        }
        rows.sortBy { it.first }
        val gold = rows.getOrNull(0)?.second ?: 0
        val elixir = rows.getOrNull(1)?.second ?: 0
        val dark = rows.getOrNull(2)?.second ?: 0
        return LootInfo(gold, elixir, dark)
    }

    fun detectDeadBaseCollectors(bitmap: Bitmap): List<PointF> {
        val w = bitmap.width
        val h = bitmap.height
        val xStart = (w * 0.14f).toInt()
        val xEnd = (w * 0.86f).toInt()
        val yStart = (h * 0.14f).toInt()
        val yEnd = (h * 0.78f).toInt()

        val hsv = FloatArray(3)
        val candidates = mutableListOf<PointF>()
        val step = max(4, w / 260)

        for (y in yStart until yEnd step step) {
            for (x in xStart until xEnd step step) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]

                // Full Elixir Collector (saturated magenta/purple) or Full Gold Mine (bright yellow-gold)
                val isFullElixir = (hue in 285f..335f) && sat > 0.52f && value > 0.55f
                val isFullGold = (hue in 38f..56f) && sat > 0.65f && value > 0.68f
                if (isFullElixir || isFullGold) {
                    candidates.add(PointF(x.toFloat(), y.toFloat()))
                }
            }
        }

        // Cluster nearby detections into distinct collector centers
        val clustered = mutableListOf<PointF>()
        val clusterRadius = w * 0.045f
        for (pt in candidates) {
            if (clustered.none { hypot(it.x - pt.x, it.y - pt.y) < clusterRadius }) {
                clustered.add(pt)
            }
        }
        return clustered
    }

    fun scanDeploymentBar(bitmap: Bitmap): List<BarCard> {
        val w = bitmap.width
        val h = bitmap.height
        val yTop = (h * 0.84f).toInt()
        val yBot = (h * 0.98f).toInt()
        val yMid = (yTop + yBot) / 2
        val xStart = (w * 0.03f).toInt()
        val xEnd = (w * 0.97f).toInt()

        val hsv = FloatArray(3)
        val cards = mutableListOf<BarCard>()
        var inCard = false
        var cardStartX = 0
        var purplePx = 0
        var bluePx = 0
        var totalPx = 0

        for (x in xStart until xEnd step 3) {
            var brightCount = 0
            for (y in yTop until yBot step 4) {
                val p = bitmap.getPixel(x, y)
                Color.colorToHSV(p, hsv)
                if (hsv[2] > 0.24f) {
                    brightCount++
                    if (inCard) {
                        totalPx++
                        if (hsv[1] > 0.42f && hsv[0] in 255f..335f) purplePx++
                        if (hsv[1] > 0.45f && hsv[0] in 195f..250f) bluePx++
                    }
                }
            }
            val columnActive = brightCount >= ((yBot - yTop) / 4) * 0.45
            if (columnActive && !inCard) {
                inCard = true
                cardStartX = x
                purplePx = 0
                bluePx = 0
                totalPx = 1
            } else if (!columnActive && inCard) {
                val cardW = x - cardStartX
                if (cardW in (w * 0.03f).toInt()..(w * 0.09f).toInt()) {
                    val purpleRatio = purplePx.toFloat() / max(1, totalPx)
                    val blueRatio = bluePx.toFloat() / max(1, totalPx)
                    val role = when {
                        purpleRatio > 0.14f && purpleRatio > blueRatio -> CardRole.HERO
                        blueRatio > 0.20f -> CardRole.SPELL
                        else -> CardRole.TROOP
                    }
                    cards.add(BarCard(cards.size, PointF((cardStartX + x) / 2f, yMid.toFloat()), role))
                }
                inCard = false
            }
        }

        if (cards.isEmpty()) {
            // Safe fallback grid
            for (i in 0 until 8) {
                val cx = w * (0.08f + i * 0.068f)
                cards.add(BarCard(i, PointF(cx, yMid.toFloat()), CardRole.TROOP))
            }
        }
        return cards
    }

    fun extractRedLinePoints(bitmapWithTroopSelected: Bitmap): List<PointF> {
        val w = bitmapWithTroopSelected.width
        val h = bitmapWithTroopSelected.height
        val xStart = (w * 0.08f).toInt()
        val xEnd = (w * 0.92f).toInt()
        val yStart = (h * 0.13f).toInt()
        val yEnd = (h * 0.78f).toInt()

        val hsv = FloatArray(3)
        val redPoints = mutableListOf<PointF>()
        val step = max(5, w / 220)

        for (y in yStart until yEnd step step) {
            for (x in xStart until xEnd step step) {
                val p = bitmapWithTroopSelected.getPixel(x, y)
                Color.colorToHSV(p, hsv)
                val isRed = (hsv[0] <= 14f || hsv[0] >= 344f) && hsv[1] > 0.48f && hsv[2] > 0.45f
                if (isRed) {
                    redPoints.add(PointF(x.toFloat(), y.toFloat()))
                }
            }
        }

        if (redPoints.size < 12) {
            return listOf(
                PointF(w * 0.22f, h * 0.45f),
                PointF(w * 0.30f, h * 0.32f),
                PointF(w * 0.40f, h * 0.22f),
                PointF(w * 0.55f, h * 0.20f),
                PointF(w * 0.68f, h * 0.30f),
                PointF(w * 0.78f, h * 0.44f)
            )
        }

        // Compute outer perimeter points shifted slightly outward onto playable grass
        val cx = w * 0.50f
        val cy = h * 0.45f
        val sectorMap = mutableMapOf<Int, Pair<Float, PointF>>()
        for (pt in redPoints) {
            val dx = pt.x - cx
            val dy = pt.y - cy
            val angleDeg = ((Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0).toInt()
            val sector = angleDeg / 15 // 24 angular sectors around the base
            val dist = hypot(dx, dy)
            val existing = sectorMap[sector]
            if (existing == null || dist > existing.first) {
                // Push 22px outward from center so tap lands cleanly outside the red border
                val norm = max(1f, dist)
                val outX = (pt.x + (dx / norm) * 24f).coerceIn(w * 0.06f, w * 0.94f)
                val outY = (pt.y + (dy / norm) * 24f).coerceIn(h * 0.12f, h * 0.80f)
                sectorMap[sector] = Pair(dist, PointF(outX, outY))
            }
        }
        return sectorMap.toSortedMap().values.map { it.second }
    }
}
