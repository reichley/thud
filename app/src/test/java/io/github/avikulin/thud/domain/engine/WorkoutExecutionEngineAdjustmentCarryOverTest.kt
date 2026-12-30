package io.github.avikulin.thud.domain.engine

import io.github.avikulin.thud.data.db.WorkoutDao
import io.github.avikulin.thud.data.entity.Workout
import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.repository.WorkoutRepository
import io.github.avikulin.thud.domain.model.AdjustmentScope
import io.github.avikulin.thud.domain.model.AdjustmentType
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.service.ServiceStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Speed/incline adjustments must not start a later step above its plan unless
 * the runner asked for that carry-over. Replays the imported-interval run where
 * a warm-up HR speed-up started the first 6:06 interval near 5:06/mi.
 */
class WorkoutExecutionEngineAdjustmentCarryOverTest {

    private lateinit var state: ServiceStateHolder
    private lateinit var engine: WorkoutExecutionEngine
    private var elapsedSeconds = 0
    private val events = mutableListOf<WorkoutEvent>()

    @Before
    fun setUp() {
        state = ServiceStateHolder().apply {
            userLthrBpm = 170
            hrSettlingTimeSeconds = 0
            hrOutOfRangeHoldSeconds = 0
            hrMinTimeBetweenAdjSeconds = 0
            hrSpeedAdjustmentKph = 0.2
        }
        engine = WorkoutExecutionEngine(
            repository = WorkoutRepository(UnusedWorkoutDao()),
            hrDataProvider = { emptyList() },
            powerDataProvider = { emptyList() },
            stateHolder = state,
            scope = CoroutineScope(Dispatchers.Unconfined)
        )
        elapsedSeconds = 0
        events.clear()
        CoroutineScope(Dispatchers.Unconfined).launch {
            engine.events.collect { events.add(it) }
        }
    }

    @Test
    fun importedIntervalRunDoesNotStartFirstIntervalAtWarmupSpeedUp() {
        loadImportedIntervalWorkout(AdjustmentScope.ALL_STEPS)
        startAtPlan(WARMUP_KPH)

        // Warm-up HR auto-adjust raised the belt to about 7.35 mph (1.197 × plan).
        raiseSpeedByHr(targetSpeedKph = WARMUP_KPH * WARMUP_SPEEDUP)
        assertEquals(WARMUP_KPH * WARMUP_SPEEDUP, currentEffectiveSpeed(), 0.25)

        engine.skipToNextStep()
        assertEquals(
            "Interval 1 must start at its planned 9.84 mph, not the warm-up speed-up",
            INTERVAL_KPH,
            currentEffectiveSpeed(),
            0.02
        )
        settleAt(INTERVAL_KPH)
        assertEquals(1.0, engine.getSpeedAdjustmentCoefficient(), 0.001)
    }

    @Test
    fun importedIntervalRunManualSlowdownCarriesToLaterIntervalsButNotRecoveries() {
        loadImportedIntervalWorkout(AdjustmentScope.ALL_STEPS)
        startAtPlan(WARMUP_KPH)
        raiseSpeedByHr(targetSpeedKph = WARMUP_KPH * WARMUP_SPEEDUP)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)

        // Runner slowed interval 1 to about 10.7 mph (1.087 × plan).
        val slowed = INTERVAL_KPH * INTERVAL_SLOWDOWN
        manualSpeed(slowed)
        engine.skipToNextStep() // recovery
        assertEquals(
            "Recovery must start at its own plan, not the interval coefficient",
            RECOVERY_KPH,
            currentEffectiveSpeed(),
            0.02
        )
        settleAt(RECOVERY_KPH)

        engine.skipToNextStep() // interval 2
        assertEquals(
            "Later intervals keep a manual slowdown from an earlier interval",
            slowed,
            currentEffectiveSpeed(),
            0.05
        )
        settleAt(slowed)
    }

    @Test
    fun hrSpeedChangeOnAnIntervalDoesNotChangeTheNextIntervalStart() {
        loadTwoIntervals(AdjustmentScope.ALL_STEPS)
        startAtPlan(INTERVAL_KPH)
        raiseSpeedByHr(targetSpeedKph = INTERVAL_KPH + 0.4)
        assertTrue(engine.getSpeedAdjustmentCoefficient() > 1.01)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        assertEquals(1.0, engine.getSpeedAdjustmentCoefficient(), 0.001)
        settleAt(INTERVAL_KPH)
    }

    @Test
    fun powerSpeedChangeDoesNotCarryToTheNextStep() {
        loadWorkout(
            scope = AdjustmentScope.ALL_STEPS,
            steps = listOf(
                step(1, StepType.RUN, INTERVAL_KPH, auto = AutoAdjustMode.POWER, powerMin = 90.0, powerMax = 100.0),
                step(2, StepType.RUN, INTERVAL_KPH)
            )
        )
        startAtPlan(INTERVAL_KPH)
        raiseSpeedByPower(targetSpeedKph = INTERVAL_KPH + 0.4)
        assertTrue(engine.getSpeedAdjustmentCoefficient() > 1.01)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)
    }

    @Test
    fun manualSpeedUpOnAnIntervalCarriesToTheNextIntervalUnderAllSteps() {
        loadTwoIntervals(AdjustmentScope.ALL_STEPS)
        startAtPlan(INTERVAL_KPH)
        val faster = INTERVAL_KPH + 0.8
        manualSpeed(faster)

        engine.skipToNextStep()
        assertEquals(faster, currentEffectiveSpeed(), 0.05)
        settleAt(faster)
    }

    @Test
    fun manualSpeedUpDoesNotCarryFromIntervalToRecoveryOrCooldown() {
        loadImportedIntervalWorkout(AdjustmentScope.ALL_STEPS)
        startAtPlan(WARMUP_KPH)
        engine.skipToNextStep()
        settleAt(INTERVAL_KPH)
        manualSpeed(INTERVAL_KPH + 0.8)

        engine.skipToNextStep()
        assertEquals(RECOVERY_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(RECOVERY_KPH)

        // Advance through remaining recover/interval pairs to cooldown.
        repeat(8) {
            engine.skipToNextStep()
            val plan = currentStep().paceTargetKph
            if (currentStep().type != StepType.RUN) {
                assertEquals(plan, currentEffectiveSpeed(), 0.02)
            }
            settleAt(currentEffectiveSpeed())
        }
        engine.skipToNextStep()
        assertEquals(COOLDOWN_KPH, currentEffectiveSpeed(), 0.02)
        assertEquals(StepType.COOLDOWN, currentStep().type)
    }

    @Test
    fun oneStepScopeKeepsManualChangeOnTheSameRepeatIdentityOnly() {
        loadImportedIntervalWorkout(AdjustmentScope.ONE_STEP)
        val steps = engine.getExecutionSteps()
        val intervalKeys = steps.filter { it.type == StepType.RUN }.map { it.stepIdentityKey }.distinct()
        assertTrue("Imported repeats should share interval identity keys, got $intervalKeys", intervalKeys.size == 1)

        startAtPlan(WARMUP_KPH)
        raiseSpeedByHr(targetSpeedKph = WARMUP_KPH * WARMUP_SPEEDUP)
        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)

        val faster = INTERVAL_KPH + 0.6
        manualSpeed(faster)
        engine.skipToNextStep() // recovery, different identity
        assertEquals(RECOVERY_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(RECOVERY_KPH)

        engine.skipToNextStep() // interval 2, same identity as interval 1
        assertEquals(faster, currentEffectiveSpeed(), 0.05)
        settleAt(faster)
    }

    @Test
    fun oneStepScopeDoesNotCarryHrAdjustOntoTheNextRepeatOfTheSameInterval() {
        val repeatId = 2L
        loadWorkout(
            AdjustmentScope.ONE_STEP,
            listOf(
                dbStep(1, StepType.WARMUP, WARMUP_KPH),
                WorkoutStep(
                    id = repeatId,
                    workoutId = 1,
                    orderIndex = 1,
                    type = StepType.REPEAT,
                    durationType = DurationType.TIME,
                    durationSeconds = 0,
                    paceTargetKph = 0.0,
                    inclineTargetPercent = 0.0,
                    repeatCount = 2
                ),
                dbStep(
                    3, StepType.RUN, INTERVAL_KPH,
                    auto = AutoAdjustMode.HR, hrMin = 90.0, hrMax = 95.0,
                    parentRepeat = repeatId
                ),
                dbStep(4, StepType.RECOVER, RECOVERY_KPH, parentRepeat = repeatId),
                dbStep(5, StepType.COOLDOWN, COOLDOWN_KPH)
            )
        )
        startAtPlan(WARMUP_KPH)
        engine.skipToNextStep()
        settleAt(INTERVAL_KPH)
        raiseSpeedByHrOnCurrentRunStep()
        assertTrue(engine.getSpeedAdjustmentCoefficient() > 1.01)

        engine.skipToNextStep()
        settleAt(RECOVERY_KPH)
        engine.skipToNextStep()
        assertEquals(
            "HR auto-adjust on interval 1 must not start interval 2 above plan",
            INTERVAL_KPH,
            currentEffectiveSpeed(),
            0.02
        )
    }

    @Test
    fun warmupToMainAndMainToCooldownResetEvenWithoutAttachedDefaultPhases() {
        loadImportedIntervalWorkout(AdjustmentScope.ALL_STEPS)
        startAtPlan(WARMUP_KPH)
        manualSpeed(WARMUP_KPH + 0.5)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)

        manualSpeed(INTERVAL_KPH + 0.4)
        // Jump to cooldown by skipping remaining main steps.
        while (currentStep().type != StepType.COOLDOWN) {
            engine.skipToNextStep()
            if (currentStep().type == StepType.COOLDOWN) break
            settleAt(currentEffectiveSpeed())
        }
        assertEquals(COOLDOWN_KPH, currentEffectiveSpeed(), 0.02)
        assertEquals(0.0, engine.getInclineAdjustmentOffset(), 0.001)
    }

    @Test
    fun attachedDefaultWarmupPhaseStillResetsWhenEnteringTheMainWorkout() {
        val workout = Workout(id = 7, name = "Stitched", adjustmentScope = AdjustmentScope.ALL_STEPS)
        val warmup = listOf(dbStep(1, StepType.WARMUP, WARMUP_KPH))
        val main = listOf(dbStep(2, StepType.RUN, INTERVAL_KPH), dbStep(3, StepType.COOLDOWN, COOLDOWN_KPH))
        assertTrue(engine.loadStitchedWorkout(workout, main, warmup, null))
        engine.onElapsedTimeUpdate(0)
        engine.start()
        settleAt(WARMUP_KPH)
        manualSpeed(WARMUP_KPH + 0.7)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)
    }

    @Test
    fun pauseAndResumeKeepTheCurrentStepSpeedIncludingHrAdjust() {
        loadTwoIntervals(AdjustmentScope.ALL_STEPS)
        startAtPlan(INTERVAL_KPH)
        raiseSpeedByHr(targetSpeedKph = INTERVAL_KPH + 0.4)
        val adjusted = currentEffectiveSpeed()

        engine.pause()
        engine.resume()
        assertEquals(adjusted, engine.getEffectiveSpeed(currentStep()), 0.02)

        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(INTERVAL_KPH)
    }

    @Test
    fun skipPreviousAndNextReapplyCarryOverRules() {
        loadImportedIntervalWorkout(AdjustmentScope.ALL_STEPS)
        startAtPlan(WARMUP_KPH)
        engine.skipToNextStep()
        settleAt(INTERVAL_KPH)
        val faster = INTERVAL_KPH + 0.5
        manualSpeed(faster)

        engine.skipToNextStep() // recovery
        assertEquals(RECOVERY_KPH, currentEffectiveSpeed(), 0.02)
        settleAt(RECOVERY_KPH)
        engine.skipToPreviousStep() // back to interval 1
        assertEquals(faster, currentEffectiveSpeed(), 0.05)
        settleAt(faster)

        engine.skipToPreviousStep() // imported workout can return to warmup
        assertEquals(
            "Returning to warm-up must not keep the interval speed-up",
            WARMUP_KPH,
            currentEffectiveSpeed(),
            0.02
        )
    }

    @Test
    fun restoredRunKeepsCurrentStepSpeedThenAppliesCarryOverOnTheNextStep() = runBlocking {
        loadTwoIntervals(AdjustmentScope.ALL_STEPS)
        startAtPlan(INTERVAL_KPH)
        raiseSpeedByHr(targetSpeedKph = INTERVAL_KPH + 0.4)
        val live = engine.getSpeedAdjustmentCoefficient()
        val persisted = engine.exportPersistenceState()!!

        engine.reset()
        loadTwoIntervals(AdjustmentScope.ALL_STEPS)
        engine.onElapsedTimeUpdate(elapsedSeconds)
        engine.restoreFromPersistedState(persisted, isPaused = true)
        assertEquals(live, engine.getSpeedAdjustmentCoefficient(), 0.001)

        engine.resume()
        engine.skipToNextStep()
        assertEquals(INTERVAL_KPH, currentEffectiveSpeed(), 0.02)
    }

    @Test
    fun progressionUsesOnlyTheCarryOverCoefficientAndDoesNotRewriteItFromBeltLag() {
        loadWorkout(
            scope = AdjustmentScope.ALL_STEPS,
            steps = listOf(
                step(1, StepType.RUN, INTERVAL_KPH),
                step(2, StepType.RUN, 12.0, paceEndKph = 14.0, durationSeconds = 20),
                step(3, StepType.RUN, INTERVAL_KPH)
            )
        )
        startAtPlan(INTERVAL_KPH)
        val faster = INTERVAL_KPH + 0.5
        manualSpeed(faster)

        engine.skipToNextStep()
        assertEquals(12.0 * (faster / INTERVAL_KPH), currentEffectiveSpeed(), 0.05)
        settleAt(12.0 * (faster / INTERVAL_KPH))
        // Belt lag during the ramp must not eat the carried manual coefficient.
        engine.onTelemetryUpdate(12.0, 0.0, 120.0)
        engine.onElapsedTimeUpdate(elapsedSeconds + 5)
        elapsedSeconds += 5
        assertEquals(faster / INTERVAL_KPH, engine.getSpeedAdjustmentCoefficient(), 0.02)

        engine.skipToNextStep()
        assertEquals(faster, currentEffectiveSpeed(), 0.05)
        settleAt(faster)
    }

    @Test
    fun zeroPaceRecoveryDoesNotCorruptCoefficientOrTheNextInterval() {
        loadWorkout(
            scope = AdjustmentScope.ALL_STEPS,
            steps = listOf(
                step(1, StepType.RUN, INTERVAL_KPH),
                step(2, StepType.RECOVER, 0.0),
                step(3, StepType.RUN, INTERVAL_KPH)
            )
        )
        startAtPlan(INTERVAL_KPH)
        manualSpeed(INTERVAL_KPH + 0.5)

        engine.skipToNextStep()
        // Recovery imported with pace 0. Belt may sit at a crawl; that must not
        // write Inf/NaN into the coefficient.
        engine.onTelemetryUpdate(1.6, 0.0, 120.0)
        engine.onTelemetryUpdate(1.6, 0.0, 120.0)
        assertTrue(engine.getSpeedAdjustmentCoefficient().isFinite())

        engine.skipToNextStep()
        val next = currentEffectiveSpeed()
        assertTrue("Next interval speed must stay finite, got $next", next.isFinite())
        assertEquals(INTERVAL_KPH + 0.5, next, 0.05)
    }

    @Test
    fun manualInclineOffsetCarriesToTheSameKindAndResetsOnAKindChange() {
        loadWorkout(
            scope = AdjustmentScope.ALL_STEPS,
            steps = listOf(
                step(1, StepType.RUN, INTERVAL_KPH, incline = 1.0),
                step(2, StepType.RUN, INTERVAL_KPH, incline = 1.0),
                step(3, StepType.RECOVER, RECOVERY_KPH, incline = 1.0)
            )
        )
        startAtPlan(INTERVAL_KPH, incline = 1.0)
        manualIncline(2.0)
        assertEquals(1.0, engine.getInclineAdjustmentOffset(), 0.05)

        engine.skipToNextStep()
        assertEquals(1.0, engine.getInclineAdjustmentOffset(), 0.05)
        settleAt(INTERVAL_KPH, incline = 2.0)

        engine.skipToNextStep()
        assertEquals(0.0, engine.getInclineAdjustmentOffset(), 0.05)
        assertEquals(1.0, currentEffectiveIncline(), 0.05)
    }

    @Test
    fun hrInclineAdjustDoesNotCarryToTheNextInterval() {
        loadWorkout(
            scope = AdjustmentScope.ALL_STEPS,
            steps = listOf(
                step(
                    1, StepType.RUN, INTERVAL_KPH, incline = 1.0,
                    auto = AutoAdjustMode.HR, hrMin = 80.0, hrMax = 85.0,
                    adjustment = AdjustmentType.INCLINE
                ),
                step(2, StepType.RUN, INTERVAL_KPH, incline = 1.0)
            )
        )
        startAtPlan(INTERVAL_KPH, incline = 1.0)
        raiseInclineByHr()
        assertTrue(engine.getInclineAdjustmentOffset() > 0.2)

        engine.skipToNextStep()
        assertEquals(0.0, engine.getInclineAdjustmentOffset(), 0.05)
        assertEquals(1.0, currentEffectiveIncline(), 0.05)
    }

    // ==================== Harness ====================

    private fun loadImportedIntervalWorkout(scope: AdjustmentScope) {
        // Warmup + 5 × (interval, recovery) + cooldown = 12 execution steps,
        // matching a Garmin repeat import with ordinary WARMUP/COOLDOWN steps.
        val steps = mutableListOf(
            dbStep(1, StepType.WARMUP, WARMUP_KPH, auto = AutoAdjustMode.HR, hrMin = 70.0, hrMax = 80.0)
        )
        val repeatId = 2L
        steps.add(
            WorkoutStep(
                id = repeatId,
                workoutId = 1,
                orderIndex = 1,
                type = StepType.REPEAT,
                durationType = DurationType.TIME,
                durationSeconds = 0,
                paceTargetKph = 0.0,
                inclineTargetPercent = 0.0,
                repeatCount = 5
            )
        )
        steps.add(dbStep(3, StepType.RUN, INTERVAL_KPH, parentRepeat = repeatId))
        steps.add(dbStep(4, StepType.RECOVER, RECOVERY_KPH, parentRepeat = repeatId))
        steps.add(dbStep(5, StepType.COOLDOWN, COOLDOWN_KPH))
        loadWorkout(scope, steps)
        assertEquals(12, engine.getExecutionSteps().size)
    }

    private fun loadTwoIntervals(scope: AdjustmentScope) {
        loadWorkout(
            scope,
            listOf(
                dbStep(1, StepType.RUN, INTERVAL_KPH, auto = AutoAdjustMode.HR, hrMin = 90.0, hrMax = 95.0),
                dbStep(2, StepType.RUN, INTERVAL_KPH)
            )
        )
    }

    private fun loadWorkout(scope: AdjustmentScope, steps: List<WorkoutStep>) {
        val workout = Workout(id = 1, name = "Carry-over", adjustmentScope = scope)
        assertTrue(engine.loadStitchedWorkout(workout, steps, warmupSteps = null, cooldownSteps = null))
    }

    private fun startAtPlan(speedKph: Double, incline: Double = 0.0) {
        engine.onElapsedTimeUpdate(elapsedSeconds)
        engine.start()
        settleAt(speedKph, incline)
    }

    private fun settleAt(speedKph: Double, incline: Double = 0.0) {
        engine.onTelemetryUpdate(speedKph, incline, 120.0)
        engine.onTelemetryUpdate(speedKph, incline, 120.0)
        tick(1)
    }

    private fun manualSpeed(speedKph: Double) {
        // First sample lets the belt match the engine command; later samples
        // are the runner changing speed on the console or HUD.
        engine.onTelemetryUpdate(currentEffectiveSpeed(), currentEffectiveIncline(), 120.0)
        engine.onTelemetryUpdate(speedKph, currentEffectiveIncline(), 120.0)
        engine.onTelemetryUpdate(speedKph, currentEffectiveIncline(), 120.0)
        tick(1)
    }

    private fun manualIncline(incline: Double) {
        engine.onTelemetryUpdate(currentEffectiveSpeed(), currentEffectiveIncline(), 120.0)
        Thread.sleep(1100)
        engine.onTelemetryUpdate(currentEffectiveSpeed(), incline, 120.0)
        engine.onTelemetryUpdate(currentEffectiveSpeed(), incline, 120.0)
    }

    private fun raiseSpeedByHr(targetSpeedKph: Double) {
        val lowHr = 110.0
        var commanded = currentEffectiveSpeed()
        var guard = 0
        while (commanded + 0.05 < targetSpeedKph && guard < 40) {
            tick(1)
            val before = events.size
            engine.onHeartRateUpdate(lowHr)
            val adjusted = events.drop(before).filterIsInstance<WorkoutEvent.SpeedAdjusted>().lastOrNull()
            if (adjusted != null) {
                commanded = adjusted.newSpeedKph
            }
            engine.onTelemetryUpdate(commanded, currentEffectiveIncline(), lowHr)
            guard++
        }
        assertTrue(
            "HR auto-adjust should raise speed toward $targetSpeedKph, last command=$commanded coeff=${engine.getSpeedAdjustmentCoefficient()}",
            engine.getSpeedAdjustmentCoefficient() > 1.01
        )
        settleAt(commanded)
    }

    private fun raiseSpeedByHrOnCurrentRunStep() {
        raiseSpeedByHr(INTERVAL_KPH + 0.4)
    }

    private fun raiseSpeedByPower(targetSpeedKph: Double) {
        state.powerSettlingTimeSeconds = 0
        state.powerMinTimeBetweenAdjSeconds = 0
        var commanded = currentEffectiveSpeed()
        var guard = 0
        while (commanded + 0.05 < targetSpeedKph && guard < 40) {
            tick(1)
            val before = events.size
            engine.onPowerUpdate(150.0)
            val adjusted = events.drop(before).filterIsInstance<WorkoutEvent.SpeedAdjusted>().lastOrNull()
            if (adjusted != null) {
                commanded = adjusted.newSpeedKph
            }
            engine.onTelemetryUpdate(commanded, currentEffectiveIncline(), 120.0)
            guard++
        }
        settleAt(commanded)
    }

    private fun raiseInclineByHr() {
        var commandedIncline = currentEffectiveIncline()
        var guard = 0
        while (engine.getInclineAdjustmentOffset() < 0.4 && guard < 20) {
            tick(1)
            val before = events.size
            engine.onHeartRateUpdate(110.0)
            val adjusted = events.drop(before).filterIsInstance<WorkoutEvent.InclineAdjusted>().lastOrNull()
            if (adjusted != null) {
                commandedIncline = adjusted.newInclinePercent
            }
            engine.onTelemetryUpdate(currentEffectiveSpeed(), commandedIncline, 110.0)
            guard++
        }
        Thread.sleep(1100)
        engine.onTelemetryUpdate(currentEffectiveSpeed(), currentEffectiveIncline(), 110.0)
    }

    private fun tick(seconds: Int) {
        elapsedSeconds += seconds
        engine.onElapsedTimeUpdate(elapsedSeconds)
    }

    private fun currentStep(): ExecutionStep {
        return when (val s = engine.state.value) {
            is WorkoutExecutionState.Running -> s.currentStep
            is WorkoutExecutionState.Paused -> s.currentStep
            else -> error("No current step in ${engine.state.value}")
        }
    }

    private fun currentEffectiveSpeed(): Double = engine.getEffectiveSpeed(currentStep())

    private fun currentEffectiveIncline(): Double = engine.getEffectiveIncline(currentStep())

    private fun step(
        id: Long,
        type: StepType,
        pace: Double,
        incline: Double = 0.0,
        auto: AutoAdjustMode = AutoAdjustMode.NONE,
        hrMin: Double? = null,
        hrMax: Double? = null,
        powerMin: Double? = null,
        powerMax: Double? = null,
        adjustment: AdjustmentType? = if (auto == AutoAdjustMode.NONE) null else AdjustmentType.SPEED,
        paceEndKph: Double? = null,
        durationSeconds: Int = 60
    ) = dbStep(
        id, type, pace, incline, auto, hrMin, hrMax, adjustment, paceEndKph, durationSeconds, powerMin, powerMax
    )

    private fun dbStep(
        id: Long,
        type: StepType,
        pace: Double,
        incline: Double = 0.0,
        auto: AutoAdjustMode = AutoAdjustMode.NONE,
        hrMin: Double? = null,
        hrMax: Double? = null,
        adjustment: AdjustmentType? = if (auto == AutoAdjustMode.NONE) null else AdjustmentType.SPEED,
        paceEndKph: Double? = null,
        durationSeconds: Int = 60,
        powerMin: Double? = null,
        powerMax: Double? = null,
        parentRepeat: Long? = null
    ) = WorkoutStep(
        id = id,
        workoutId = 1,
        orderIndex = id.toInt(),
        type = type,
        durationType = DurationType.TIME,
        durationSeconds = durationSeconds,
        paceTargetKph = pace,
        paceEndTargetKph = paceEndKph,
        inclineTargetPercent = incline,
        autoAdjustMode = auto,
        adjustmentType = adjustment,
        hrTargetMinPercent = hrMin,
        hrTargetMaxPercent = hrMax,
        powerTargetMinPercent = powerMin,
        powerTargetMaxPercent = powerMax,
        parentRepeatStepId = parentRepeat,
        earlyEndCondition = EarlyEndCondition.NONE
    )

    private class UnusedWorkoutDao : WorkoutDao {
        override fun getAllWorkouts(): Flow<List<Workout>> = flowOf(emptyList())
        override suspend fun getWorkoutById(id: Long): Workout? = null
        override suspend fun getSystemWorkout(type: String): Workout? = null
        override suspend fun getWorkoutByGarminId(garminWorkoutId: Long): Workout? = null
        override suspend fun updateLastExecutedAt(workoutId: Long, timestamp: Long) {}
        override suspend fun insertWorkout(workout: Workout): Long = 0
        override suspend fun updateWorkout(workout: Workout) {}
        override suspend fun deleteWorkout(workout: Workout) {}
        override suspend fun getStepsForWorkoutOnce(workoutId: Long): List<WorkoutStep> = emptyList()
        override suspend fun insertStep(step: WorkoutStep): Long = 0
        override suspend fun insertSteps(steps: List<WorkoutStep>) {}
        override suspend fun deleteAllStepsForWorkout(workoutId: Long) {}
    }

    companion object {
        private const val WARMUP_KPH = 9.884
        private const val INTERVAL_KPH = 15.84
        private const val RECOVERY_KPH = 8.0
        private const val COOLDOWN_KPH = 9.884
        private const val WARMUP_SPEEDUP = 1.197
        private const val INTERVAL_SLOWDOWN = 1.087
    }
}
