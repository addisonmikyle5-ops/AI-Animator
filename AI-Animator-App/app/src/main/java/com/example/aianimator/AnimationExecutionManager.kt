package com.example.aianimator

enum class AnimationExecutionState {
    IDLE,
    GENERATING,
    READY,
    WAITING_FOR_APPROVAL,
    RUNNING,
    PAUSED,
    STOPPED,
    COMPLETED,
    ERROR
}

data class AnimationExecutionSnapshot(
    val state: AnimationExecutionState = AnimationExecutionState.IDLE,
    val plan: AnimationPlan? = null,
    val keyframeIndex: Int = 0,
    val error: String? = null
)

class AnimationExecutionManager {
    private var generationId = 0L
    private var current = AnimationExecutionSnapshot()

    @Synchronized
    fun snapshot(): AnimationExecutionSnapshot = current

    @Synchronized
    fun beginGeneration(): Long? {
        if (current.state !in setOf(
                AnimationExecutionState.IDLE,
                AnimationExecutionState.READY,
                AnimationExecutionState.WAITING_FOR_APPROVAL,
                AnimationExecutionState.STOPPED,
                AnimationExecutionState.ERROR
            )
        ) return null

        generationId++
        current = AnimationExecutionSnapshot(state = AnimationExecutionState.GENERATING)
        return generationId
    }

    @Synchronized
    fun generationSucceeded(requestId: Long, plan: AnimationPlan): Boolean {
        if (requestId != generationId || current.state != AnimationExecutionState.GENERATING) return false
        current = AnimationExecutionSnapshot(state = AnimationExecutionState.READY, plan = plan)
        return true
    }

    @Synchronized
    fun generationFailed(requestId: Long, message: String): Boolean {
        if (requestId != generationId || current.state != AnimationExecutionState.GENERATING) return false
        current = AnimationExecutionSnapshot(
            state = AnimationExecutionState.ERROR,
            error = message.ifBlank { "Could not generate an animation plan." }
        )
        return true
    }

    @Synchronized
    fun requestApproval(): Boolean = transition(
        from = AnimationExecutionState.READY,
        to = AnimationExecutionState.WAITING_FOR_APPROVAL
    )

    @Synchronized
    fun approve(): Boolean {
        if (current.state != AnimationExecutionState.WAITING_FOR_APPROVAL || current.plan == null) return false
        current = current.copy(state = AnimationExecutionState.RUNNING, keyframeIndex = 0, error = null)
        return true
    }

    @Synchronized
    fun cancelApproval(): Boolean = transition(
        from = AnimationExecutionState.WAITING_FOR_APPROVAL,
        to = AnimationExecutionState.READY
    )

    @Synchronized
    fun pause(): Boolean = transition(AnimationExecutionState.RUNNING, AnimationExecutionState.PAUSED)

    @Synchronized
    fun resume(): Boolean = transition(AnimationExecutionState.PAUSED, AnimationExecutionState.RUNNING)

    @Synchronized
    fun complete(): Boolean {
        val plan = current.plan ?: return false
        if (current.state != AnimationExecutionState.RUNNING ||
            current.keyframeIndex != plan.keyframes.lastIndex
        ) return false
        current = current.copy(state = AnimationExecutionState.COMPLETED, error = null)
        return true
    }

    @Synchronized
    fun restart(): Boolean {
        val plan = current.plan ?: return false
        if (current.state !in setOf(
                AnimationExecutionState.RUNNING,
                AnimationExecutionState.PAUSED,
                AnimationExecutionState.STOPPED,
                AnimationExecutionState.COMPLETED,
                AnimationExecutionState.ERROR
            )
        ) return false
        current = AnimationExecutionSnapshot(
            state = AnimationExecutionState.RUNNING,
            plan = plan,
            keyframeIndex = 0
        )
        return true
    }

    @Synchronized
    fun nextStep(): Boolean {
        val plan = current.plan ?: return false
        if (current.state != AnimationExecutionState.RUNNING ||
            current.keyframeIndex >= plan.keyframes.lastIndex
        ) return false
        current = current.copy(keyframeIndex = current.keyframeIndex + 1)
        return true
    }

    @Synchronized
    fun previousStep(): Boolean {
        if (current.state != AnimationExecutionState.RUNNING || current.keyframeIndex <= 0) return false
        current = current.copy(keyframeIndex = current.keyframeIndex - 1)
        return true
    }

    @Synchronized
    fun stop(): Boolean {
        if (current.state == AnimationExecutionState.IDLE || current.state == AnimationExecutionState.STOPPED) {
            return false
        }
        generationId++
        current = current.copy(state = AnimationExecutionState.STOPPED, error = null)
        return true
    }

    @Synchronized
    fun reset(): Boolean {
        generationId++
        current = AnimationExecutionSnapshot()
        return true
    }

    private fun transition(from: AnimationExecutionState, to: AnimationExecutionState): Boolean {
        if (current.state != from) return false
        current = current.copy(state = to, error = null)
        return true
    }
}
