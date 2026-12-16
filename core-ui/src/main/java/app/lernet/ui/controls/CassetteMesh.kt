package app.lernet.ui.controls

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

private data class Vertex3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vertex3) = Vertex3(x + other.x, y + other.y, z + other.z)
}

private data class MeshTriangle(val a: Vertex3, val b: Vertex3, val c: Vertex3, val normal: Vertex3, val pigment: Color)

internal data class ProjectedFace(
    val a: Offset,
    val b: Offset,
    val c: Offset,
    val az: Float,
    val bz: Float,
    val cz: Float,
    val color: Color,
) {
    val depth get() = (az + bz + cz) / 3f
}

/** Mesh exported from the approved Blender cassette, with separate dock, shell and reel. */
internal class CassetteMesh private constructor(private val parts: List<List<MeshTriangle>>) {
    fun view(yaw: Float, pitch: Float, spread: Float, area: Size): List<ProjectedFace> {
        if (area.width <= 0f || area.height <= 0f) return emptyList()
        val wide = area.width / area.height
        val scale = area.width / (2f * (max(5.2f, 3.10f * wide) + .43f * spread))
        val orient = Orientation(yaw, pitch)
        val projected = ArrayList<ProjectedFace>()
        fun pixel(v: Vertex3) = Offset(area.width / 2f + v.x * scale, area.height / 2f - (v.y - spread * .08f) * scale)
        fun drawPart(index: Int, at: Vertex3, spin: Float = 0f) {
            val c = cos(spin)
            val s = sin(spin)
            fun spin(v: Vertex3) = Vertex3(v.x * c - v.y * s, v.x * s + v.y * c, v.z)
            fun move(v: Vertex3) = orient.rotate(spin(v) + at)
            for (triangle in parts[index]) {
                val normal = orient.rotate(spin(triangle.normal))
                if (normal.z < -.12f) continue
                val a = move(triangle.a)
                val b = move(triangle.b)
                val cPoint = move(triangle.c)
                val light = .61f + .49f * max(0f, -.36f * normal.x + .55f * normal.y + .75f * normal.z)
                val sheen = .17f * max(0f, normal.z * normal.z * normal.z)
                val raw = triangle.pigment
                val shade = Color(
                    (raw.red * light + sheen).coerceAtMost(1f), (raw.green * light + sheen).coerceAtMost(1f),
                    (raw.blue * light + sheen * .92f).coerceAtMost(1f)
                )
                projected += ProjectedFace(pixel(a), pixel(b), pixel(cPoint), a.z, b.z, cPoint.z, shade)
            }
        }
        drawPart(0, Vertex3(0f, -1.05f * spread, 0f))
        drawPart(1, Vertex3(0f, .50f * spread, 1.14f * spread))
        drawPart(2, Vertex3(1.49f, .112f + .63f * spread, .88f + 2.06f * spread), .38f)
        drawPart(2, Vertex3(2.47f, .112f + .63f * spread, .88f + 2.06f * spread), 1.22f)
        projected.sortBy { it.depth }
        return projected
    }

    fun pixels(yaw: Float, pitch: Float, spread: Float, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0)
        val colors = IntArray(width * height)
        val depth = FloatArray(colors.size) { Float.NEGATIVE_INFINITY }
        for (face in view(yaw, pitch, spread, Size(width.toFloat(), height.toFloat()))) {
            rasterize(face, width, height, colors, depth)
        }
        return colors
    }

    private fun rasterize(face: ProjectedFace, width: Int, height: Int, colors: IntArray, depth: FloatArray) {
        val (a, b, c) = face
        val determinant = (b.y - c.y) * (a.x - c.x) + (c.x - b.x) * (a.y - c.y)
        if (abs(determinant) < .001f) return
        val left = floor(minOf(a.x, b.x, c.x)).toInt().coerceAtLeast(0)
        val right = ceil(maxOf(a.x, b.x, c.x)).toInt().coerceAtMost(width - 1)
        val top = floor(minOf(a.y, b.y, c.y)).toInt().coerceAtLeast(0)
        val bottom = ceil(maxOf(a.y, b.y, c.y)).toInt().coerceAtMost(height - 1)
        val pigment = face.color.toArgb()
        val inverse = 1f / determinant
        for (y in top..bottom) {
            val py = y + .5f - c.y
            val fromA = (c.x - b.x) * py
            val fromB = (a.x - c.x) * py
            val row = y * width
            for (x in left..right) {
                val px = x + .5f - c.x
                val wa = ((b.y - c.y) * px + fromA) * inverse
                val wb = ((c.y - a.y) * px + fromB) * inverse
                val wc = 1f - wa - wb
                if (wa < -.0001f || wb < -.0001f || wc < -.0001f) continue
                val z = face.az * wa + face.bz * wb + face.cz * wc
                val index = row + x
                if (z > depth[index]) {
                    colors[index] = pigment
                    depth[index] = z
                }
            }
        }
    }

    private class Orientation(yaw: Float, pitch: Float) {
        private val cy = cos(yaw)
        private val sy = sin(yaw)
        private val cx = cos(pitch)
        private val sx = sin(pitch)
        private val cz = cos(-.14f)
        private val sz = sin(-.14f)

        fun rotate(v: Vertex3): Vertex3 {
            val y = v.y * cx - v.z * sx
            val z = v.y * sx + v.z * cx
            val x = v.x * cy + z * sy
            return Vertex3(x * cz - y * sz, x * sz + y * cz, -v.x * sy + z * cy)
        }
    }

    companion object {
        // AAPT expands assets ending in .gz and renames the entry. Keep the payload and path identical on both clients.
        const val ASSET_PATH = "instrument/svetovod-mechanism.meshbin"

        fun read(source: InputStream): CassetteMesh = DataInputStream(GZIPInputStream(source).buffered()).use { input ->
            require(input.readInt() == 0x4c4e4d31) { "Invalid cassette mesh" }
            fun vertex() = Vertex3(input.readShort() / 4096f, input.readShort() / 4096f, input.readShort() / 4096f)
            CassetteMesh(
                List(3) {
                    buildList {
                        repeat(input.readUnsignedShort()) {
                            val color = Color(input.readUnsignedByte(), input.readUnsignedByte(), input.readUnsignedByte())
                            repeat(input.readInt()) { add(MeshTriangle(vertex(), vertex(), vertex(), vertex(), color)) }
                        }
                    }
                }
            )
        }
    }
}
