package com.bodle.voice

/**
 * Pure decision rules for backup restore, split out of
 * MainActivity so the desktop tests can cover them.
 */
object BackupRestore {

    /**
     * Restore dedups voices by name+reference text and skips
     * ones already on the phone. That silently dropped the
     * real mua when the existing copy had none (extracted
     * before 1.1.20) and the backup did: the voice was
     * skipped whole, kiss file and all. A skipped voice
     * whose kiss is missing — no kiss_path, or the file it
     * points at is gone — gets the backup's kiss attached
     * instead. An existing kiss file is never overwritten.
     */
    fun shouldAttachKiss(
        existingKissPath: String,
        existingKissFileExists: Boolean,
        backupHasKiss: Boolean,
    ): Boolean = backupHasKiss &&
        (existingKissPath.isEmpty() || !existingKissFileExists)

    /**
     * Restored effect preset, clamped to the effects that
     * exist. This was hardcoded 0..4 from when there were
     * five effects, so restoring a backup with any of the
     * six newer effects （雨天/室内/车内/楼梯/商场/海边）
     * silently reset it to 酒吧.
     */
    fun clampEffectPreset(value: Int, effectCount: Int): Int =
        value.coerceIn(0, (effectCount - 1).coerceAtLeast(0))
}
