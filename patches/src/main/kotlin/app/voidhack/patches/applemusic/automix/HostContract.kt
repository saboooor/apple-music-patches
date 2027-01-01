package app.voidhack.patches.applemusic.automix

import app.morphe.patcher.patch.BytecodePatchContext
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Stubs are compile-only. Check every host call left in the extension DEX against the actual app,
 * including inherited interface methods. A Kotlin property and its DEX getter can have different names.
 */
internal fun BytecodePatchContext.verifyHostContract() {
    val checked = mutableSetOf<String>()
    fun verify(owner: String, member: String, matches: (ClassDef) -> Boolean) {
        if (!owner.startsWith("Lcom/apple/") && !owner.startsWith("Lcom/google/android/exoplayer2/")) return
        if (!checked.add(member)) return
        fun resolves(type: String): Boolean {
            val def = classDefByOrNull(type) ?: return false
            if (matches(def)) return true
            return def.superclass?.let { resolves(it) } == true || def.interfaces.any { resolves(it) }
        }
        check(resolves(owner)) { "Unsupported Apple Music player member $member" }
    }

    classDefForEach { cls ->
        if (!cls.type.startsWith("Lapp/voidhack/extension/applemusic/automix/")) return@classDefForEach
        for (method in cls.methods) {
            val body = method.implementation ?: continue
            for (insn in body.instructions) {
                when (val ref = (insn as? ReferenceInstruction)?.reference) {
                    is MethodReference -> verify(ref.definingClass, ref.toString()) { def ->
                        def.methods.any {
                            it.name == ref.name && it.returnType == ref.returnType &&
                                    it.parameterTypes == ref.parameterTypes
                        }
                    }
                    is FieldReference -> verify(ref.definingClass, ref.toString()) { def ->
                        def.fields.any { it.name == ref.name && it.type == ref.type }
                    }
                }
            }
        }
    }
    check(checked.isNotEmpty()) { "The AutoMix extension is missing" }
    check(classDefBy("Lkotlin/Unit;").fields.any { it.name == "a" && it.type == "Lkotlin/Unit;" })
    val row = classDefBy("Lcom/apple/android/music/settings2/model/b\$b\$b;")
    check(row.methods.count {
        it.name == "<init>" && it.parameterTypes.size == 7 &&
            it.parameterTypes.take(4).map(CharSequence::toString) ==
                listOf("Ljava/lang/String;", "Ljava/lang/String;", "Z", "Ljava/lang/String;") &&
            it.parameterTypes.last().toString() == "I"
    } == 1)
}
