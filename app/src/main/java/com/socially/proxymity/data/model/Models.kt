package com.socially.proxymity.data.model


data class User(
    val uid: String = "",
    val displayName: String = "",
    val groups: List<String> = emptyList(),
    val pointsPerGroup: Map<String, Long> = emptyMap(),
)


data class Group(
    val id: String = "",
    val name: String = "",
    val members: List<String> = emptyList(),
    val points: Map<String, Long> = emptyMap(), // uid -> points
)


// Pair session for proximity accounting


data class ProximityEvent(
    val groupId: String,
    val a: String,
    val b: String,
    val startedAt: Long,
    val endedAt: Long,
    val seconds: Long,
    val pointsAwarded: Long
)