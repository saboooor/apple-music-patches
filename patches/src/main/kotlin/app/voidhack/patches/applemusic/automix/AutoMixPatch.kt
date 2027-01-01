package app.voidhack.patches.applemusic.automix

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.Compatibility
import app.voidhack.patches.applemusic.shared.appleMusicBytecodePatch
import app.voidhack.patches.applemusic.shared.appleMusicCompatibility
import app.voidhack.patches.applemusic.shared.enableSettingsEntry
import app.voidhack.patches.applemusic.shared.thirdPartyLicensesPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val PLAYER = "Lcom/apple/android/music/playback/player/PlayerAudioFadeControl;"
private const val ITEM = "Lcom/apple/android/music/playback/model/PlayerMediaItem;"
private const val ANALYSIS = "Lcom/apple/android/music/mediaapi/models/AudioAnalysis;"
private const val CONTROL = "Lcom/google/android/exoplayer2/AudioFadeControl;"
private const val HOLDER = "Lcom/google/android/exoplayer2/MediaPeriodHolder;"
private const val PROCESSORS = "[Lcom/google/android/exoplayer2/audio/AudioProcessor;"
private const val SINK = "Lcom/google/android/exoplayer2/audio/DefaultAudioSink;"
private const val MIX = "Lapp/voidhack/extension/applemusic/automix/AutoMix;"
private const val SETTINGS = "Lapp/voidhack/extension/applemusic/automix/Settings;"
private const val DSP = "Lapp/voidhack/extension/applemusic/automix/BlendProcessor;"
private const val CATEGORY = "Lcom/apple/android/music/settings2/model/b\$a;"

// Only original, verified release builds. Upstream also carries beta targets.
private val testedVersions = setOf("7.1.0", "7.0.3", "7.0.2", "7.0.1", "7.0.0")
private val music = Compatibility(
    name = checkNotNull(appleMusicCompatibility.name),
    packageName = checkNotNull(appleMusicCompatibility.packageName),
    appIconColor = appleMusicCompatibility.appIconColor,
    apkFileType = ApkFileType.XAPK,
    signatures = setOf(
        "88ba590ec2e1ea33c4458daf59489faee2cef297a9b4071e18cf82ef531100aa",
        "771d8674d3d9837c9edf11b11873443998f19105abcecab425ed9b8e6fefff9b",
    ),
    targets = appleMusicCompatibility.targets.filter { it.version in testedVersions },
)

private fun BytecodePatchContext.player(name: String, result: String, vararg parameters: String) =
    Fingerprint(definingClass = PLAYER, name = name, isStatic = false, returnType = result,
        parameters = parameters.toList()).method

// Patcher 2.1 needs an explicit local register. Never overwrite the receiver in a
// method without locals. The fallback must be able to run with every parameter intact.
private fun BytecodePatchContext.fadeHook(name: String, result: String, vararg params: String) =
    player(name, result, *params).also { method ->
        val parameterWords = 1 + params.size + params.count { it == "J" || it == "D" }
        check(checkNotNull(method.implementation).registerCount > parameterWords) {
            "No local register for the AutoMix hook in $name"
        }
    }

private fun BytecodePatchContext.installPlayback() {
    val host = classDefBy(PLAYER)
    for (field in listOf("transitionDataAvailable", "fadePhase", "paused", "renderers", "secondTrackOffsetUs")) {
        check(host.fields.any { it.name == field }) { "Missing fade control field $field" }
    }
    player("getPlayerMediaItemFromPeriodHolder", ITEM, HOLDER)
    // Observe the original eligibility decision, including album and repeat exclusions.
    // Leave the result register and the branch that consumes it unchanged.
    val attempt = player("maybeStartCrossFading", "Z", HOLDER, HOLDER, "J")
    val gate = attempt.instructions.withIndex().single { (_, instruction) ->
        val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        ref?.definingClass == PLAYER && ref.name == "canFadeBetweenPeriods" && ref.returnType == "Z"
    }
    val result = attempt.instructions[gate.index + 1]
    check(result.opcode == Opcode.MOVE_RESULT && checkNotNull(attempt.implementation).registerCount <= 16)
    val allowed = (result as OneRegisterInstruction).registerA
    attempt.addInstructions(gate.index + 2,
        "invoke-static {p0, v$allowed}, $MIX->eligibility(${CONTROL}Z)V")
    player("setComposerTransition", "Z", ITEM, ITEM).addInstructions(0,
        "invoke-static/range {p0 .. p2}, $MIX->begin($CONTROL$ITEM$ITEM)V")
    player("prepareFeature", "Lcom/apple/android/music/renderer/javanative/Feature\$FeatureNativePtr;",
        ANALYSIS, "J").addInstructions(0,
        "invoke-static/range {p0 .. p3}, $MIX->feature($CONTROL${ANALYSIS}J)V")
    fadeHook("maybeDoFadeOut", "V", HOLDER, "J").addInstructions(0, """
        invoke-static/range {p0 .. p3}, $MIX->hold($CONTROL${HOLDER}J)Z
        move-result v0
        if-eqz v0, :stock
        return-void
        :stock
        nop
    """)
    // Preserve all of the host's safety gates before this call. -1 means use the original method.
    fadeHook("setCrossFadeInProgress", "Z", HOLDER, HOLDER, "J").addInstructions(0, """
        invoke-static/range {p0 .. p4}, $MIX->start($CONTROL$HOLDER${HOLDER}J)I
        move-result v0
        if-ltz v0, :stock
        if-eqz v0, :wait
        const/4 v0, 0x1
        return v0
        :wait
        const/4 v0, 0x0
        return v0
        :stock
        nop
    """)
    // The USB DAC patch wraps doCrossFade. Keep its suppression check outside
    // AutoMix regardless of which of the two patches ran first.
    val native = "voidhackNativeDoCrossFade"
    val tick = if (classDefBy(PLAYER).methods.any { it.name == native }) native else "doCrossFade"
    fadeHook(tick, "V", HOLDER, HOLDER, "J").addInstructions(0, """
        invoke-static/range {p0 .. p4}, $MIX->tick($CONTROL$HOLDER${HOLDER}J)Z
        move-result v0
        if-eqz v0, :stock
        return-void
        :stock
        nop
    """)
    player("setCrossFadeState", "V", "I").addInstructions(0,
        "invoke-static/range {p0 .. p1}, $MIX->mode(${CONTROL}I)V")
    player("reset", "V").addInstructions(0, "invoke-static/range {p0 .. p0}, $MIX->reset($CONTROL)V")
}

private fun BytecodePatchContext.installProcessors() {
    val ctor = Fingerprint(definingClass = SINK, name = "<init>", parameters = listOf(
        "Lcom/google/android/exoplayer2/audio/AudioCapabilities;",
        "Lcom/google/android/exoplayer2/audio/DefaultAudioSink\$AudioProcessorChain;", "Z", "Z"
    )).method
    // Insert before assignment so the host still owns and initializes its final fields.
    val fields = setOf("toIntPcmAvailableAudioProcessors", "toFloatPcmAvailableAudioProcessors")
    val assignments = ctor.instructions.mapIndexedNotNull { index, instruction ->
        if (instruction.opcode != Opcode.IPUT_OBJECT) return@mapIndexedNotNull null
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        if (field.name !in fields || field.type != PROCESSORS) return@mapIndexedNotNull null
        Triple(index, field.name, instruction as TwoRegisterInstruction)
    }
    check(assignments.size == 2 && assignments.map { it.second }.toSet() == fields)
    for ((index, _, instruction) in assignments.asReversed()) {
        val sink = instruction.registerB
        val array = instruction.registerA
        ctor.addInstructions(index, """
            invoke-static {v$sink, v$array}, $DSP->append(Ljava/lang/Object;$PROCESSORS)$PROCESSORS
            move-result-object v$array
        """)
    }
}

// Apple's decoder writes native 16-bit PCM into direct buffers whose Java
// view can still be big-endian. Fix only Sonic's input read. Its output
// buffer is already native and must keep its own position and byte order.
private fun BytecodePatchContext.installPcm16Input() {
    val buffer = "Ljava/nio/ByteBuffer;"
    val shorts = "Ljava/nio/ShortBuffer;"
    val queue = Fingerprint(
        definingClass = "Lcom/google/android/exoplayer2/audio/SonicAudioProcessor;",
        name = "queueInput", isStatic = false, parameters = listOf(buffer), returnType = "V",
    ).method
    val input = checkNotNull(queue.implementation).registerCount - 1
    val read = queue.instructions.withIndex().single { (_, instruction) ->
        val method = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction is FiveRegisterInstruction &&
            instruction.registerCount == 1 && instruction.registerC == input &&
            method?.definingClass == buffer && method.name == "asShortBuffer" && method.returnType == shorts
    }
    check(queue.instructions[read.index + 1].opcode == Opcode.MOVE_RESULT_OBJECT)
    queue.replaceInstruction(read.index, "invoke-static {p1}, $DSP->pcm16View($buffer)$shorts")
}

// Native high-resolution integer input already has a float conversion chain.
// Direct stereo float input normally bypasses both chains. Insert just the
// AutoMix processor there, keeping the host speed processor off for both routes.
private fun BytecodePatchContext.installFloatInput() {
    val configure = Fingerprint(
        definingClass = SINK, name = "configure", returnType = "V",
        parameters = listOf("I", "I", "I", "I", "[I", "I", "I"),
    ).method
    val code = configure.instructions
    val registerCount = checkNotNull(configure.implementation).registerCount
    fun parameter(index: Int) = code.filter { it.opcode == Opcode.MOVE_FROM16 }
        .map { it as TwoRegisterInstruction }.single { it.registerB == registerCount - 8 + index }.registerA
    val encoding = parameter(1)
    val channels = parameter(2)
    val select = code.indices.single { index ->
        val ref = (code[index] as? ReferenceInstruction)?.reference as? FieldReference
        ref?.definingClass == SINK && ref.name == "toIntPcmAvailableAudioProcessors" &&
            code[index].opcode == Opcode.IGET_OBJECT
    }
    val read = (code[select - 2] as ReferenceInstruction).reference as FieldReference
    check(read.name == "toFloatPcmAvailableAudioProcessors" && code[select - 3].opcode == Opcode.IF_EQZ)
    val array = (code[select] as TwoRegisterInstruction).registerA
    val floatPath = (code[select - 3] as OneRegisterInstruction).registerA
    check(code[select + 1].opcode == Opcode.IF_EQZ && code[select + 2].opcode == Opcode.IGET_OBJECT)
    val processing = (code[select + 1] as OneRegisterInstruction).registerA
    val scratch = (code[select + 2] as TwoRegisterInstruction).registerA
    val registers = setOf(encoding, channels, array, floatPath, processing, scratch)
    check(registers.size == 6 && registers.all { it < 16 }) { "Unexpected float PCM selection" }
    configure.addInstructions(select + 1, """
        invoke-static {v$array, v$encoding, v$channels}, $DSP->directFloat(${PROCESSORS}II)$PROCESSORS
        move-result-object v$scratch
        if-eqz v$scratch, :normal
        move-object v$array, v$scratch
        const/4 v$floatPath, 0x1
        const/4 v$processing, 0x1
        :normal
        nop
    """)
}

private fun BytecodePatchContext.installFloatClock() {
    // The origin is the sink's exact playout timestamp, including queued gapless changes.
    val apply = Fingerprint(
        definingClass = SINK, name = "applyPlaybackParameters", returnType = "V",
        parameters = listOf("Lcom/google/android/exoplayer2/PlaybackParameters;", "J"),
    ).method
    val checkpoint = apply.instructions.withIndex().single { (_, instruction) ->
        val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        ref?.definingClass == "Lcom/google/android/exoplayer2/audio/DefaultAudioSink\$Configuration;" &&
            ref.name == "framesToDurationUs" && ref.returnType == "J"
    }
    val timestamp = apply.instructions[checkpoint.index + 1]
    check(timestamp.opcode == Opcode.MOVE_RESULT_WIDE && checkNotNull(apply.implementation).registerCount <= 16)
    val time = (timestamp as OneRegisterInstruction).registerA
    apply.addInstructions(checkpoint.index + 2,
        "invoke-static {p0, v$time, v${time + 1}}, $DSP->checkpoint(Ljava/lang/Object;J)V")

    // Let the host advance its checkpoint queue using the original playout position.
    // Only correct its 1x branch. The integer chain handles its own tempo changes.
    val speed = Fingerprint(
        definingClass = SINK, name = "applySpeedup", parameters = listOf("J"), returnType = "J",
    ).method
    val code = speed.instructions
    val identity = code.indices.single { index ->
        val ref = (code[index] as? ReferenceInstruction)?.reference as? FieldReference
        ref?.definingClass == SINK && ref.name == "playbackParametersOffsetUs" &&
            code[index].opcode == Opcode.IGET_WIDE && code[index + 1].opcode == Opcode.ADD_LONG_2ADDR
    }
    val playout = checkNotNull(speed.implementation).registerCount - 2
    check((code[identity + 1] as TwoRegisterInstruction).registerA == playout && playout < 255)
    speed.addInstructions(identity, """
        invoke-static/range {p0 .. p2}, $DSP->mediaTime(Ljava/lang/Object;J)J
        move-result-wide p1
    """)
}

private fun BytecodePatchContext.installSettings() {
    Fingerprint(definingClass = "Lcom/apple/android/music/AppleMusicApplication;", name = "onCreate",
        returnType = "V", parameters = emptyList()).method.addInstructions(0,
        "invoke-static/range {p0 .. p0}, $SETTINGS->init(Landroid/app/Application;)V")
    val method = Fingerprint(definingClass = "Lcom/apple/android/music/settings2/model/SettingsViewModel;",
        name = "getAudioCategory", returnType = CATEGORY).method
    val call = method.instructions.withIndex().single { (_, instruction) ->
        val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        ref?.definingClass == CATEGORY && ref.name == "<init>" &&
                ref.parameterTypes.getOrNull(1)?.toString() == "Ljava/util/List;"
    }
    val list = when (val instruction = call.value) {
        is FiveRegisterInstruction -> instruction.registerE
        is RegisterRangeInstruction -> instruction.startRegister + 2
        else -> error("Unexpected audio settings constructor")
    }
    method.addInstructions(call.index, """
        invoke-static/range {v$list .. v$list}, $SETTINGS->addRow(Ljava/util/List;)Ljava/util/List;
        move-result-object v$list
    """)
}

@Suppress("unused")
val autoMixPatch = appleMusicBytecodePatch(
    name = "AutoMix",
    description = "Adds beat matching, beat loops and adaptive transitions to Automatic crossfade, including stereo Lossless and Hi-Res Lossless. Verbose mode shows live status.",
    default = true,
) {
    category("Audio & Playback")
    dependsOn(thirdPartyLicensesPatch)
    compatibleWith(music)
    extendWith("extensions/applemusic/automix.mpe")
    execute {
        verifyHostContract()
        enableSettingsEntry("autoMix")
        installPlayback()
        installProcessors()
        installPcm16Input()
        installFloatInput()
        installFloatClock()
        installSettings()
    }
}
