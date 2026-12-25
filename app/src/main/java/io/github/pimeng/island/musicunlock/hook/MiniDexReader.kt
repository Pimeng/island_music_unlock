package io.github.pimeng.island.musicunlock.hook

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Lightweight, zero-dependency pure-Kotlin DEX reader (DEX 035~041).
 *
 * Parses string/type/proto/field/method tables, class definitions, and scans Dalvik bytecode
 * instructions with exact payload handling (packed-switch / sparse-switch / fill-array-data).
 */
internal class MiniDexReader(private val data: ByteArray) {

    data class FieldRef(
        val owner: String,
        val name: String,
        val type: String
    )

    data class MethodRef(
        val owner: String,
        val name: String,
        val descriptor: String
    )

    data class ClassDef(
        val descriptor: String,
        val superDescriptor: String?,
        val accessFlags: Int,
        val classDataOff: Int
    )

    data class EncodedField(
        val fieldIdx: Int,
        val accessFlags: Int
    )

    data class EncodedMethod(
        val methodIdx: Int,
        val accessFlags: Int,
        val codeOff: Int
    )

    data class ClassData(
        val staticFields: List<EncodedField>,
        val instanceFields: List<EncodedField>,
        val directMethods: List<EncodedMethod>,
        val virtualMethods: List<EncodedMethod>
    ) {
        fun allMethods(): List<EncodedMethod> = directMethods + virtualMethods
    }

    sealed class CodeEvent {
        abstract val pc: Int

        data class ConstString(override val pc: Int, val value: String) : CodeEvent()
        data class FieldOp(
            override val pc: Int,
            val opcode: Int,
            val ref: FieldRef
        ) : CodeEvent()

        data class MethodCall(
            override val pc: Int,
            val opcode: Int,
            val ref: MethodRef
        ) : CodeEvent()
    }

    data class MethodScan(
        val events: List<CodeEvent>,
        val strings: Set<String>,
        val insnsCount: Int
    ) {
        fun hasString(s: String): Boolean = s in strings
        fun callsMethod(owner: String? = null, name: String? = null, descriptor: String? = null): Boolean =
            events.any { ev ->
                ev is CodeEvent.MethodCall &&
                    (owner == null || ev.ref.owner == owner) &&
                    (name == null || ev.ref.name == name) &&
                    (descriptor == null || ev.ref.descriptor == descriptor)
            }
    }

    private val buf: ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

    val stringIdsSize: Int
    private val stringIdsOff: Int
    val typeIdsSize: Int
    private val typeIdsOff: Int
    val protoIdsSize: Int
    private val protoIdsOff: Int
    val fieldIdsSize: Int
    private val fieldIdsOff: Int
    val methodIdsSize: Int
    private val methodIdsOff: Int
    val classDefsSize: Int
    private val classDefsOff: Int

    private val stringCache: Array<String?>
    private val protoDescCache: Array<String?>
    private val fieldRefCache: Array<FieldRef?>
    private val methodRefCache: Array<MethodRef?>

    init {
        require(data.size >= 112) { "DEX too small: ${data.size}" }
        require(
            data[0] == 'd'.code.toByte() &&
                data[1] == 'e'.code.toByte() &&
                data[2] == 'x'.code.toByte() &&
                data[3] == '\n'.code.toByte()
        ) { "Invalid DEX magic" }

        stringIdsSize = buf.getInt(56)
        stringIdsOff = buf.getInt(60)
        typeIdsSize = buf.getInt(64)
        typeIdsOff = buf.getInt(68)
        protoIdsSize = buf.getInt(72)
        protoIdsOff = buf.getInt(76)
        fieldIdsSize = buf.getInt(80)
        fieldIdsOff = buf.getInt(84)
        methodIdsSize = buf.getInt(88)
        methodIdsOff = buf.getInt(92)
        classDefsSize = buf.getInt(96)
        classDefsOff = buf.getInt(100)

        // Reject truncated tables before allocating lookup arrays from the DEX header.
        fun checkTable(offset: Int, count: Int, width: Int) {
            require(offset in 0..data.size && count in 0..(data.size - offset) / width) {
                "Invalid DEX table: offset=$offset, count=$count, width=$width"
            }
        }
        checkTable(stringIdsOff, stringIdsSize, 4)
        checkTable(typeIdsOff, typeIdsSize, 4)
        checkTable(protoIdsOff, protoIdsSize, 12)
        checkTable(fieldIdsOff, fieldIdsSize, 8)
        checkTable(methodIdsOff, methodIdsSize, 8)
        checkTable(classDefsOff, classDefsSize, 32)

        stringCache = arrayOfNulls(stringIdsSize)
        protoDescCache = arrayOfNulls(protoIdsSize)
        fieldRefCache = arrayOfNulls(fieldIdsSize)
        methodRefCache = arrayOfNulls(methodIdsSize)
    }

    fun getString(idx: Int): String {
        if (idx < 0 || idx >= stringIdsSize) return ""
        stringCache[idx]?.let { return it }
        val strDataOff = buf.getInt(stringIdsOff + idx * 4)
        var pos = strDataOff
        // Read utf16_size (uleb128)
        val utf16Size = readUleb128(pos)
        pos += uleb128Size(pos)
        val decoded = decodeMutf8(pos, utf16Size)
        stringCache[idx] = decoded
        return decoded
    }

    fun getTypeDescriptor(typeIdx: Int): String {
        if (typeIdx < 0 || typeIdx >= typeIdsSize) return ""
        val descIdx = buf.getInt(typeIdsOff + typeIdx * 4)
        return getString(descIdx)
    }

    fun getProtoDescriptor(protoIdx: Int): String {
        if (protoIdx < 0 || protoIdx >= protoIdsSize) return "()V"
        protoDescCache[protoIdx]?.let { return it }
        val off = protoIdsOff + protoIdx * 12
        val returnTypeIdx = buf.getInt(off + 4)
        val paramsOff = buf.getInt(off + 8)
        val sb = StringBuilder()
        sb.append('(')
        if (paramsOff != 0) {
            val size = buf.getInt(paramsOff)
            for (i in 0 until size) {
                val pTypeIdx = buf.getShort(paramsOff + 4 + i * 2).toInt() and 0xFFFF
                sb.append(getTypeDescriptor(pTypeIdx))
            }
        }
        sb.append(')')
        sb.append(getTypeDescriptor(returnTypeIdx))
        val desc = sb.toString()
        protoDescCache[protoIdx] = desc
        return desc
    }

    fun getFieldRef(fieldIdx: Int): FieldRef {
        fieldRefCache[fieldIdx]?.let { return it }
        val off = fieldIdsOff + fieldIdx * 8
        val classIdx = buf.getShort(off).toInt() and 0xFFFF
        val typeIdx = buf.getShort(off + 2).toInt() and 0xFFFF
        val nameIdx = buf.getInt(off + 4)
        val ref = FieldRef(
            owner = getTypeDescriptor(classIdx),
            name = getString(nameIdx),
            type = getTypeDescriptor(typeIdx)
        )
        fieldRefCache[fieldIdx] = ref
        return ref
    }

    fun getMethodRef(methodIdx: Int): MethodRef {
        methodRefCache[methodIdx]?.let { return it }
        val off = methodIdsOff + methodIdx * 8
        val classIdx = buf.getShort(off).toInt() and 0xFFFF
        val protoIdx = buf.getShort(off + 2).toInt() and 0xFFFF
        val nameIdx = buf.getInt(off + 4)
        val ref = MethodRef(
            owner = getTypeDescriptor(classIdx),
            name = getString(nameIdx),
            descriptor = getProtoDescriptor(protoIdx)
        )
        methodRefCache[methodIdx] = ref
        return ref
    }

    fun getClassDef(index: Int): ClassDef {
        val off = classDefsOff + index * 32
        val classIdx = buf.getInt(off)
        val accessFlags = buf.getInt(off + 4)
        val superIdx = buf.getInt(off + 8)
        val classDataOff = buf.getInt(off + 24)
        return ClassDef(
            descriptor = getTypeDescriptor(classIdx),
            superDescriptor = if (superIdx == -1) null else getTypeDescriptor(superIdx),
            accessFlags = accessFlags,
            classDataOff = classDataOff
        )
    }

    fun findClass(descriptor: String): ClassDef? {
        for (i in 0 until classDefsSize) {
            val off = classDefsOff + i * 32
            val classIdx = buf.getInt(off)
            if (getTypeDescriptor(classIdx) == descriptor) {
                return getClassDef(i)
            }
        }
        return null
    }

    inline fun forEachClass(action: (ClassDef) -> Unit) {
        for (i in 0 until classDefsSize) {
            action(getClassDef(i))
        }
    }

    fun parseClassData(classDef: ClassDef): ClassData? {
        val off = classDef.classDataOff
        if (off == 0) return null
        val cursor = IntArray(1) { off }
        val staticFieldsSize = readUleb128Advance(cursor)
        val instanceFieldsSize = readUleb128Advance(cursor)
        val directMethodsSize = readUleb128Advance(cursor)
        val virtualMethodsSize = readUleb128Advance(cursor)

        require(staticFieldsSize in 0..fieldIdsSize && instanceFieldsSize in 0..fieldIdsSize)
        require(directMethodsSize in 0..methodIdsSize && virtualMethodsSize in 0..methodIdsSize)
        val staticFields = ArrayList<EncodedField>(staticFieldsSize)
        var fieldIdx = 0
        repeat(staticFieldsSize) {
            fieldIdx += readUleb128Advance(cursor)
            val access = readUleb128Advance(cursor)
            staticFields.add(EncodedField(fieldIdx, access))
        }

        val instanceFields = ArrayList<EncodedField>(instanceFieldsSize)
        fieldIdx = 0
        repeat(instanceFieldsSize) {
            fieldIdx += readUleb128Advance(cursor)
            val access = readUleb128Advance(cursor)
            instanceFields.add(EncodedField(fieldIdx, access))
        }

        val directMethods = ArrayList<EncodedMethod>(directMethodsSize)
        var methodIdx = 0
        repeat(directMethodsSize) {
            methodIdx += readUleb128Advance(cursor)
            val access = readUleb128Advance(cursor)
            val codeOff = readUleb128Advance(cursor)
            directMethods.add(EncodedMethod(methodIdx, access, codeOff))
        }

        val virtualMethods = ArrayList<EncodedMethod>(virtualMethodsSize)
        methodIdx = 0
        repeat(virtualMethodsSize) {
            methodIdx += readUleb128Advance(cursor)
            val access = readUleb128Advance(cursor)
            val codeOff = readUleb128Advance(cursor)
            virtualMethods.add(EncodedMethod(methodIdx, access, codeOff))
        }

        return ClassData(staticFields, instanceFields, directMethods, virtualMethods)
    }

    fun scanMethodCode(codeOff: Int): MethodScan {
        if (codeOff <= 0 || codeOff + 16 > data.size) {
            return MethodScan(emptyList(), emptySet(), 0)
        }
        val insnsSize = buf.getInt(codeOff + 12)
        val insnsStart = codeOff + 16
        if (insnsSize <= 0 || insnsStart + insnsSize * 2 > data.size) {
            return MethodScan(emptyList(), emptySet(), 0)
        }

        val events = ArrayList<CodeEvent>()
        val strings = HashSet<String>()

        var pc = 0
        while (pc < insnsSize) {
            val unit0 = buf.getShort(insnsStart + pc * 2).toInt() and 0xFFFF
            val op = unit0 and 0xFF

            if (op == 0x00) {
                // nop or pseudo-instruction payload
                val step = when (unit0) {
                    0x0100 -> {
                        // packed-switch-payload: size * 2 + 4
                        if (pc + 1 < insnsSize) {
                            val size = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                            size * 2 + 4
                        } else 1
                    }
                    0x0200 -> {
                        // sparse-switch-payload: size * 4 + 2
                        if (pc + 1 < insnsSize) {
                            val size = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                            size * 4 + 2
                        } else 1
                    }
                    0x0300 -> {
                        // fill-array-data-payload: ((size * elemWidth + 1) / 2) + 4
                        if (pc + 3 < insnsSize) {
                            val elemWidth = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                            val sizeLo = buf.getShort(insnsStart + (pc + 2) * 2).toInt() and 0xFFFF
                            val sizeHi = buf.getShort(insnsStart + (pc + 3) * 2).toInt() and 0xFFFF
                            val count = (sizeHi shl 16) or sizeLo
                            (((count.toLong() * elemWidth.toLong()) + 1L) / 2L).toInt() + 4
                        } else 1
                    }
                    else -> 1
                }
                pc += step.coerceAtLeast(1)
                continue
            }

            val width = OPCODE_WIDTHS[op]
            if (pc + width > insnsSize) break

            when (op) {
                0x1a -> {
                    // const-string vAA, string@BBBB
                    val strIdx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                    val s = getString(strIdx)
                    strings.add(s)
                    events.add(CodeEvent.ConstString(pc, s))
                }
                0x1b -> {
                    // const-string/jumbo vAA, string@BBBBBBBB
                    val strIdx = buf.getInt(insnsStart + (pc + 1) * 2)
                    val s = getString(strIdx)
                    strings.add(s)
                    events.add(CodeEvent.ConstString(pc, s))
                }
                in 0x52..0x6d -> {
                    // iget* / iput* / sget* / sput*
                    val fieldIdx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                    if (fieldIdx < fieldIdsSize) {
                        events.add(CodeEvent.FieldOp(pc, op, getFieldRef(fieldIdx)))
                    }
                }
                in 0x6e..0x72, in 0x74..0x78 -> {
                    // invoke-virtual/super/direct/static/interface (normal & /range)
                    val methodIdx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                    if (methodIdx < methodIdsSize) {
                        events.add(CodeEvent.MethodCall(pc, op, getMethodRef(methodIdx)))
                    }
                }
            }

            pc += width
        }

        return MethodScan(events, strings, insnsSize)
    }

    /**
     * D8 can reuse the same const-string register for several lists. Follow only contiguous
     * iget-object / const-string / invoke instructions, discarding facts at gaps (including
     * branches and register writes). Called only for structurally plausible list initializers.
     */
    fun forEachListAdd(codeOff: Int, scan: MethodScan, action: (FieldRef, String) -> Unit) {
        val regs = arrayOfNulls<Any>(17) // iget-object uses a 4-bit destination, plus one for /range.
        val start = codeOff + 16
        var next = 0
        for (event in scan.events) {
            if (event.pc != next) regs.fill(null)
            val offset = start + event.pc * 2
            val unit = buf.getShort(offset).toInt() and 0xffff
            next = event.pc + OPCODE_WIDTHS[unit and 0xff]
            when (event) {
                is CodeEvent.ConstString -> {
                    val dest = unit ushr 8
                    if (dest < regs.size) regs[dest] = event.value
                }
                is CodeEvent.FieldOp -> {
                    if (event.opcode == OP_IGET_OBJECT) regs[(unit ushr 8) and 15] = event.ref
                    else regs.fill(null)
                }
                is CodeEvent.MethodCall -> {
                    if (event.ref.owner != "Ljava/util/List;" || event.ref.name != "add" ||
                        event.ref.descriptor != "(Ljava/lang/Object;)Z") continue
                    val args = buf.getShort(offset + 4).toInt() and 0xffff
                    val range = event.opcode == 0x78 // invoke-interface/range (3rc) or 35c
                    if (!range && event.opcode != 0x72) continue
                    val receiver = if (range) args else args and 15
                    val argument = if (range) args + 1 else (args ushr 4) and 15
                    val field = regs.getOrNull(receiver) as? FieldRef ?: continue
                    val value = regs.getOrNull(argument) as? String ?: continue
                    action(field, value)
                }
            }
        }
    }

    private fun readUleb128(start: Int): Int {
        var result = 0
        var shift = 0
        var pos = start
        while (pos < data.size) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result
    }

    private fun uleb128Size(start: Int): Int {
        var pos = start
        while (pos < data.size) {
            if ((data[pos++].toInt() and 0x80) == 0) break
        }
        return pos - start
    }

    private fun readUleb128Advance(cursor: IntArray): Int {
        var result = 0
        var shift = 0
        var pos = cursor[0]
        while (pos < data.size) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        cursor[0] = pos
        return result
    }

    private fun decodeMutf8(start: Int, utf16Size: Int): String {
        require(start in 0..data.size && utf16Size in 0..(data.size - start))
        val out = CharArray(utf16Size)
        var outIdx = 0
        var pos = start
        while (pos < data.size && outIdx < utf16Size) {
            val a = data[pos++].toInt() and 0xFF
            if (a == 0) break
            when {
                a < 0x80 -> out[outIdx++] = a.toChar()
                (a and 0xE0) == 0xC0 -> {
                    if (pos >= data.size) break
                    val b = data[pos++].toInt() and 0xFF
                    out[outIdx++] = (((a and 0x1F) shl 6) or (b and 0x3F)).toChar()
                }
                (a and 0xF0) == 0xE0 -> {
                    if (pos + 1 >= data.size) break
                    val b = data[pos++].toInt() and 0xFF
                    val c = data[pos++].toInt() and 0xFF
                    out[outIdx++] = (((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar()
                }
                else -> break
            }
        }
        return String(out, 0, outIdx)
    }

    companion object {
        const val OP_IGET_OBJECT = 0x54
        const val OP_SGET_OBJECT = 0x62

        /**
         * Loads all `classes*.dex` entries from one or more APK/ZIP paths.
         */
        fun loadFromApks(
            apkPaths: List<String>,
            onError: (String, Exception) -> Unit = { _, error -> throw error }
        ): List<MiniDexReader> {
            val readers = ArrayList<MiniDexReader>()
            for (path in apkPaths) {
                try {
                    ZipFile(File(path)).use { zip ->
                        // Resource-only splits legitimately have no DEX entries.
                        val entries = zip.entries().asSequence()
                            .filter { !it.isDirectory && it.name.startsWith("classes") && it.name.endsWith(".dex") }
                            .sortedWith(compareBy({ it.name.length }, { it.name }))
                        for (entry in entries) {
                            try {
                                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                                readers.add(MiniDexReader(bytes))
                            } catch (e: Exception) {
                                onError("$path!/${entry.name}", e)
                            }
                        }
                    }
                } catch (e: Exception) {
                    onError(path, e)
                }
            }
            return readers
        }

        fun descriptorToClassName(descriptor: String): String {
            return if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
                descriptor.substring(1, descriptor.length - 1).replace('/', '.')
            } else {
                descriptor.replace('/', '.')
            }
        }

        // Exact Dalvik instruction widths (in 16-bit code units) for opcodes 0x00..0xFF.
        private val OPCODE_WIDTHS = IntArray(256) { 1 }.apply {
            this[0x01] = 1; this[0x02] = 2; this[0x03] = 3
            this[0x04] = 1; this[0x05] = 2; this[0x06] = 3
            this[0x07] = 1; this[0x08] = 2; this[0x09] = 3
            for (op in 0x0a..0x12) this[op] = 1
            this[0x13] = 2; this[0x14] = 3; this[0x15] = 2
            this[0x16] = 2; this[0x17] = 3; this[0x18] = 5; this[0x19] = 2
            this[0x1a] = 2; this[0x1b] = 3; this[0x1c] = 2
            this[0x1d] = 1; this[0x1e] = 1
            this[0x1f] = 2; this[0x20] = 2; this[0x21] = 1
            this[0x22] = 2; this[0x23] = 2
            this[0x24] = 3; this[0x25] = 3; this[0x26] = 3
            this[0x27] = 1
            this[0x28] = 1; this[0x29] = 2; this[0x2a] = 3
            this[0x2b] = 3; this[0x2c] = 3
            for (op in 0x2d..0x3d) this[op] = 2
            for (op in 0x44..0x6d) this[op] = 2
            for (op in 0x6e..0x72) this[op] = 3
            for (op in 0x74..0x78) this[op] = 3
            for (op in 0x7b..0x8f) this[op] = 1
            for (op in 0x90..0xaf) this[op] = 2
            for (op in 0xb0..0xcf) this[op] = 1
            for (op in 0xd0..0xe2) this[op] = 2
            this[0xfa] = 4; this[0xfb] = 4
            this[0xfc] = 3; this[0xfd] = 3
            this[0xfe] = 2; this[0xff] = 2
        }
    }
}
