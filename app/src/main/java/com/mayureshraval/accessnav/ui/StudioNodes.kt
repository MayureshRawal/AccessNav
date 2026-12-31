package com.mayureshraval.accessnav.ui

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.mayureshraval.accessnav.BuildConfig
import java.util.WeakHashMap

/**
 * View-side identity registry. Authored markers never depend on translated labels, current readings,
 * sibling indexes or runtime-generated View IDs. Anonymous nodes use a conservative fingerprint.
 */
internal object StudioNodes {
    private data class Marker(val name: String, val policy: StudioIdentity.Policy? = null)
    data class Binding(val key: String, val policy: StudioIdentity.Policy)
    private val markers = WeakHashMap<View, Marker>()
    private val bindings = WeakHashMap<View, Binding>()
    private val currentVersion = "${BuildConfig.VERSION_NAME}/${BuildConfig.VERSION_CODE}"

    fun isArchivedKey(key: String): Boolean = StudioIdentity.legacyPositional(key) ||
        StudioIdentity.staleGuarded(key, currentVersion)

    fun mark(view: View, name: String, policy: StudioIdentity.Policy? = null) {
        markers[view] = Marker(name, policy)
    }

    fun key(view: View): String? = bindings[view]?.key
    fun policy(view: View): StudioIdentity.Policy = bindings[view]?.policy ?: StudioIdentity.Policy.PROTECTED

    fun bind(root: View, tab: String, scope: String, maxDepth: Int = 6) {
        val version = currentVersion
        val markerCounts = mutableMapOf<String, Int>()
        fun count(v: View, depth: Int) {
            markers[v]?.let { markerCounts[it.name] = (markerCounts[it.name] ?: 0) + 1 }
            if (v is ViewGroup && depth < maxDepth) {
                for (i in 0 until v.childCount) count(v.getChildAt(i), depth + 1)
            }
        }
        count(root, 0)

        // Capture structure before overrides are applied. Include text/description for anonymous
        // nodes rather than guessing whether that slot is still the same logical component.
        fun signature(v: View, depth: Int): String {
            val marker = markers[v]
            if (marker != null) return "named:${marker.name}:${v.javaClass.name}"
            val b = StringBuilder(v.javaClass.name)
            b.append('|').append(v.contentDescription?.toString().orEmpty())
            if (v is TextView) b.append('|').append(v.text?.toString().orEmpty())
            if (v is ViewGroup && depth < maxDepth) {
                b.append('[')
                for (i in 0 until v.childCount) {
                    b.append(StudioIdentity.digest(signature(v.getChildAt(i), depth + 1))).append(',')
                }
                b.append(']')
            }
            return b.toString()
        }

        val rootPolicy = when {
            tab == "MAPS" -> StudioIdentity.Policy.PROTECTED
            tab == "RIDE" -> StudioIdentity.Policy.APPEARANCE_ONLY
            tab == "_TABBAR_" -> StudioIdentity.Policy.APPEARANCE_ONLY
            else -> StudioIdentity.Policy.FULL
        }
        fun walk(v: View, trail: String, inherited: StudioIdentity.Policy, depth: Int, ambiguous: Boolean = false) {
            val marker = markers[v]
            val policy = if (ambiguous || (marker != null && markerCounts[marker.name] != 1)) StudioIdentity.Policy.PROTECTED
                else marker?.policy ?: if (tab == "RIDE" && depth == 0) StudioIdentity.Policy.PROTECTED else inherited
            val durable = marker != null && markerCounts[marker.name] == 1
            val nextTrail = if (durable) "id:${marker!!.name}" else trail
            val key = if (durable) StudioIdentity.stable(scope, marker!!.name)
                else StudioIdentity.guarded(version, scope, nextTrail, signature(v, depth))
            bindings[v] = Binding(key, policy)
            // Ride root cannot be edited, but its decorative children may be; explicit protected
            // sections keep their policy across all descendants. Map settings may opt in explicitly.
            val childPolicy = if (tab == "RIDE" && depth == 0 && marker == null) rootPolicy else policy
            if (v is ViewGroup && depth < maxDepth) {
                val children = (0 until v.childCount).map { v.getChildAt(it) }
                val childSignatures = children.map { StudioIdentity.digest(signature(it, depth + 1)) }
                val counts = childSignatures.groupingBy { it }.eachCount()
                val parentSignature = StudioIdentity.digest(signature(v, depth))
                for ((i, child) in children.withIndex()) {
                    val childAmbiguous = markers[child] == null && (ambiguous || (counts[childSignatures[i]] ?: 0) > 1)
                    walk(child, "$nextTrail.$parentSignature.$i", childPolicy, depth + 1, childAmbiguous)
                }
            }
        }
        walk(root, "root", rootPolicy, 0)
    }
}
