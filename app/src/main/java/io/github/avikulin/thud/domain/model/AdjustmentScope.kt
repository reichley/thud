package io.github.avikulin.thud.domain.model

/**
 * Scope of effort adjustment coefficients during workout execution.
 * Controls whether manual speed/incline adjustments affect later steps.
 * HR/power auto-adjust never carries to a later step.
 */
enum class AdjustmentScope {
    ALL_STEPS,  // Manual changes carry to later steps of the same StepType
    ONE_STEP    // Each step position has its own manual adjustments; repeat children share by position
}
