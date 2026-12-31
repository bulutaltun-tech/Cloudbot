package com.bulut.cloudbot.knowledge

/** Read-only domain vocabulary. A level is a lower bound, never proof of access. */
data class FarmModule(
    val id: String,
    val title: String,
    val area: String,
    val minFarmLevel: Int?,
    val requires: List<String>,
    val seasonal: Boolean,
    val sourceIds: List<String>,
    val mechanics: List<String>,
    val observations: List<String>
)

enum class AccessState { AVAILABLE, LOCKED, UNKNOWN }

/** Snapshot supplied by the user or a future validated observation layer. */
data class FarmSnapshot(
    val farmLevel: Int? = null,
    val observedAccessible: Set<String> = emptySet(),
    val observedLocked: Set<String> = emptySet(),
    val activeSeasonal: Set<String> = emptySet()
)

class FarmKnowledge(
    val reviewedOn: String,
    val sources: Map<String, String>,
    val modules: List<FarmModule>
) {
    private val byId = modules.associateBy { it.id }
    val topicCount: Int get() = modules.sumOf { it.mechanics.size }
    init {
        require(modules.isNotEmpty() && modules.size == byId.size)
        require(modules.all { m ->
            m.id.matches(Regex("[a-z][a-z0-9_]*")) &&
                m.title.isNotBlank() && m.area.isNotBlank() &&
                (m.minFarmLevel == null || m.minFarmLevel > 0) &&
                m.requires.distinct().size == m.requires.size &&
                m.requires.all { it != m.id && it in byId } &&
                m.mechanics.isNotEmpty() && m.mechanics.all { it.isNotBlank() } &&
                m.observations.isNotEmpty() && m.observations.all { it.isNotBlank() } &&
                m.sourceIds.isNotEmpty() && m.sourceIds.all { it in sources }
        })
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visited) return
            require(visiting.add(id)) { "Cyclic knowledge dependency" }
            byId.getValue(id).requires.forEach { visit(it) }
            visiting.remove(id)
            visited.add(id)
        }
        modules.forEach { visit(it.id) }
    }

    fun module(id: String): FarmModule? = byId[id]

    fun access(id: String, snapshot: FarmSnapshot): AccessState {
        val cache = mutableMapOf<String, AccessState>()
        fun evaluate(key: String): AccessState {
            cache[key]?.let { return it }
            val m = byId[key] ?: return AccessState.UNKNOWN
            val level = snapshot.farmLevel
            val minimum = m.minFarmLevel
            val result = when {
                key in snapshot.observedLocked -> AccessState.LOCKED
                level != null && minimum != null && level < minimum -> AccessState.LOCKED
                m.requires.any { evaluate(it) == AccessState.LOCKED } -> AccessState.LOCKED
                m.requires.any { evaluate(it) != AccessState.AVAILABLE } -> AccessState.UNKNOWN
                m.seasonal && key !in snapshot.activeSeasonal -> AccessState.UNKNOWN
                key !in snapshot.observedAccessible -> AccessState.UNKNOWN
                else -> AccessState.AVAILABLE
            }
            cache[key] = result
            return result
        }
        return evaluate(id)
    }
    fun available(snapshot: FarmSnapshot): List<FarmModule> =
        modules.filter { access(it.id, snapshot) == AccessState.AVAILABLE }
}
