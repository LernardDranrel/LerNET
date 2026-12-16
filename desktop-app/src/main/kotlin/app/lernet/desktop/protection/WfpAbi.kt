package app.lernet.desktop.protection

import com.sun.jna.Memory
import com.sun.jna.Pointer
import java.net.InetAddress
import java.util.UUID

/** WinSDK fwpmtypes.h x64 layout. No DLL is loaded and no filter is added by constructing a plan. */
internal object WfpAbi {
    const val SESSION_SIZE = 72L
    const val SESSION_TRANSACTION_TIMEOUT_OFFSET = 36L
    const val TRANSACTION_WAIT_MILLIS = 2_000
    const val FILTER_SIZE = 200L
    const val CONDITION_SIZE = 40L
    const val PROVIDER_SIZE = 64L
    const val SUBLAYER_SIZE = 72L
    const val FILTER_PROVIDER_OFFSET = 40L
    const val FILTER_LAYER_OFFSET = 64L
    const val FILTER_SUBLAYER_OFFSET = 80L
    const val FILTER_WEIGHT_OFFSET = 96L
    const val FILTER_CONDITION_COUNT_OFFSET = 112L
    const val FILTER_CONDITIONS_OFFSET = 120L
    const val FILTER_ACTION_OFFSET = 128L
    const val FILTER_CONTEXT_OFFSET = 152L
    const val FILTER_ID_OFFSET = 176L

    /** Static management session: closing it must not delete the persistent base policy. */
    fun managementSession(): Memory = Memory(SESSION_SIZE).also {
        it.clear()
        it.setInt(SESSION_TRANSACTION_TIMEOUT_OFFSET, TRANSACTION_WAIT_MILLIS)
    }

    fun guid(value: String): Memory = Memory(16).also { writeGuid(it, 0, value) }

    fun writeGuid(memory: Pointer, offset: Long, value: String) {
        val id = UUID.fromString(value)
        memory.setInt(offset, (id.mostSignificantBits ushr 32).toInt())
        memory.setShort(offset + 4, (id.mostSignificantBits ushr 16).toShort())
        memory.setShort(offset + 6, id.mostSignificantBits.toShort())
        repeat(8) { memory.setByte(offset + 8 + it, (id.leastSignificantBits ushr ((7 - it) * 8)).toByte()) }
    }

    fun readGuid(memory: Pointer, offset: Long = 0): String {
        val high = ((memory.getInt(offset).toLong() and 0xffffffffL) shl 32) or
            ((memory.getShort(offset + 4).toLong() and 0xffff) shl 16) or
            (memory.getShort(offset + 6).toLong() and 0xffff)
        var low = 0L
        repeat(8) { low = (low shl 8) or (memory.getByte(offset + 8 + it).toLong() and 0xff) }
        return UUID(high, low).toString()
    }

    const val SESSION_FLAGS_OFFSET = 32L
    const val SESSION_FLAG_DYNAMIC = 0x1
    const val MATCH_EQUAL = 0
    const val MATCH_FLAGS_ALL_SET = 6
    const val MATCH_NOT_EQUAL = 10
    const val TYPE_UINT8 = 1
    const val TYPE_UINT16 = 2
    const val TYPE_UINT32 = 3
    const val TYPE_UINT64 = 4
    const val TYPE_BYTE_ARRAY16 = 11
    const val TYPE_V4_ADDR_MASK = 0x100
    const val TYPE_V6_ADDR_MASK = 0x101
    const val CONDITION_FLAGS = "632ce23b-5167-435c-86d7-e903684aa80c"
    const val CONDITION_REMOTE_ADDRESS = "b235ae9a-1d64-49b8-a44c-5ff3d9095045"
    const val CONDITION_REMOTE_PORT = "c35a604d-d22b-4e1a-91b4-68f674ee674b"
    const val CONDITION_LOCAL_PORT = "0c1ba1af-5765-453f-af22-a8f791ac775b"
    const val CONDITION_PROTOCOL = "3971ef2b-623e-4f9a-8cb1-6e79b806b9a7"
    const val CONDITION_NEXT_HOP_INTERFACE = "93ae8f5b-7f6f-4719-98c8-14e97429ef04"
    const val CONDITION_ARRIVAL_INTERFACE = "618a9b6d-386b-4136-ad6e-b51587cfb1cd"
    const val FLAG_IS_LOOPBACK = 0x1

    /** Dynamic session: Windows removes everything it added when the handle closes or the GUI process dies. */
    fun dynamicSession(): Memory = managementSession().also { it.setInt(SESSION_FLAGS_OFFSET, SESSION_FLAG_DYNAMIC) }

    /**
     * FWPM_FILTER_CONDITION0 for every condition that needs no Windows call (all but Application).
     * Layout: GUID fieldKey @0, FWP_MATCH_TYPE @16, FWP_CONDITION_VALUE0 { type @24, union @32 }.
     */
    fun writeCondition(value: Pointer, condition: ProtectionCondition, memory: (Long) -> Memory) {
        when (condition) {
            is ProtectionCondition.Application -> error("Application id needs FwpmGetAppIdFromFileName0")
            is ProtectionCondition.Interface -> {
                value.conditionKey(if (condition.nextHop) CONDITION_NEXT_HOP_INTERFACE else CONDITION_ARRIVAL_INTERFACE, TYPE_UINT64)
                value.setPointer(32, memory(8).also { it.setLong(0, condition.luid) })
            }
            is ProtectionCondition.Protocol -> {
                value.conditionKey(CONDITION_PROTOCOL, TYPE_UINT8)
                value.setByte(32, condition.number.toByte())
            }
            is ProtectionCondition.Port -> {
                value.conditionKey(if (condition.local) CONDITION_LOCAL_PORT else CONDITION_REMOTE_PORT, TYPE_UINT16)
                value.setShort(32, condition.number.toShort())
            }
            is ProtectionCondition.RemotePortNot -> {
                value.conditionKey(CONDITION_REMOTE_PORT, TYPE_UINT16, MATCH_NOT_EQUAL)
                value.setShort(32, condition.number.toShort())
            }
            is ProtectionCondition.Address -> {
                if (condition.numeric == "::1") {
                    value.conditionKey(CONDITION_REMOTE_ADDRESS, TYPE_BYTE_ARRAY16)
                    value.setPointer(32, memory(16).also { it.setByte(15, 1) })
                } else {
                    value.conditionKey(CONDITION_REMOTE_ADDRESS, TYPE_UINT32)
                    value.setInt(32, ipv4(condition.numeric))
                }
            }
            is ProtectionCondition.Loopback -> {
                value.conditionKey(CONDITION_FLAGS, TYPE_UINT32, MATCH_FLAGS_ALL_SET)
                value.setInt(32, FLAG_IS_LOOPBACK)
            }
            is ProtectionCondition.RemoteSubnet -> writeSubnet(value, condition, memory)
        }
    }

    private fun Pointer.conditionKey(guid: String, type: Int, match: Int = MATCH_EQUAL) {
        writeGuid(this, 0, guid)
        setInt(16, match)
        setInt(24, type)
    }

    private fun writeSubnet(value: Pointer, condition: ProtectionCondition.RemoteSubnet, memory: (Long) -> Memory) {
        val bytes = numericAddress(condition.address)
        if (bytes.size == 4) {
            require(condition.prefix in 0..32)
            value.conditionKey(CONDITION_REMOTE_ADDRESS, TYPE_V4_ADDR_MASK)
            val mask = if (condition.prefix == 0) 0 else (-1 shl (32 - condition.prefix))
            value.setPointer(
                32,
                memory(8).also {
                    it.setInt(0, ipv4(condition.address) and mask)
                    it.setInt(4, mask)
                }
            )
        } else {
            require(condition.prefix in 0..128)
            value.conditionKey(CONDITION_REMOTE_ADDRESS, TYPE_V6_ADDR_MASK)
            value.setPointer(
                32,
                memory(17).also {
                    it.write(0, bytes, 0, 16)
                    it.setByte(16, condition.prefix.toByte())
                }
            )
        }
    }

    fun singleInterface(filter: Pointer): ProtectionCondition.Interface? {
        if (filter.getInt(FILTER_CONDITION_COUNT_OFFSET) != 1) return null
        val value = filter.getPointer(FILTER_CONDITIONS_OFFSET) ?: return null
        if (value.getInt(16) != MATCH_EQUAL || value.getInt(24) != TYPE_UINT64) return null
        return decodeInterface(value)
    }

    private fun decodeInterface(value: Pointer): ProtectionCondition.Interface? {
        val nextHop = when (readGuid(value)) {
            CONDITION_NEXT_HOP_INTERFACE -> true
            CONDITION_ARRIVAL_INTERFACE -> false
            else -> return null
        }
        val luid = value.getPointer(32)?.getLong(0) ?: return null
        return ProtectionCondition.Interface(luid, nextHop)
    }

    /** Numeric literals only: never resolves a name. */
    fun numericAddress(value: String): ByteArray {
        require(value.isNotBlank() && value.all { it.isDigit() || it in "abcdefABCDEF.:" }) { "Нужен числовой адрес: $value" }
        return InetAddress.getByName(value).address
    }

    /** IPv4 UINT32 and ports are host-order values, not byte-swapped network-order storage. */
    fun ipv4(value: String): Int {
        val parts = value.split('.').map { it.toInt() }
        require(parts.size == 4 && parts.all { it in 0..255 })
        return parts.fold(0) { address, part -> (address shl 8) or part }
    }
}
