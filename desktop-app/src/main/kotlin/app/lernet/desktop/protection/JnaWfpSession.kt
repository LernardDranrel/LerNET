package app.lernet.desktop.protection

import app.lernet.desktop.win32.Fwpuclnt
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.lang.ref.Reference

/** Which provider/sublayer a session may read and write. */
internal data class WfpScope(val providerKey: String?, val sublayerKey: String) {
    companion object {
        val EXPERT = WfpScope(ProtectionPlan.PROVIDER_KEY, ProtectionPlan.SUBLAYER_KEY)
        val SIMPLE = WfpScope(null, SimpleGuardPlan.SUBLAYER_KEY)
    }
}

internal class JnaWfpSession private constructor(
    private val api: Fwpuclnt,
    private val handle: Pointer,
    private val scope: WfpScope = WfpScope.EXPERT,
) : WfpSession {
    companion object {
        /**
         * Simple-mode guard session. Everything it adds is dynamic: closing the session, or the GUI
         * process ending for any reason, removes it, so a stuck block cannot outlive LerNET.
         */
        fun openDynamic(): JnaWfpSession {
            val (api, handle) = openEngine(WfpAbi.dynamicSession())
            return JnaWfpSession(api, handle, WfpScope.SIMPLE)
        }

        fun open(): JnaWfpSession {
            val (api, handle) = openEngine(WfpAbi.managementSession())
            return JnaWfpSession(api, handle)
        }

        private fun openEngine(session: Memory): Pair<Fwpuclnt, Pointer> {
            check(System.getProperty("os.name").startsWith("Windows") && Native.POINTER_SIZE == 8) {
                "Защита WFP доступна в 64-разрядной Windows"
            }
            val api = Fwpuclnt.INSTANCE
            val handle = PointerByReference()
            try {
                checked(api.FwpmEngineOpen0(null, 10, null, session, handle), "FwpmEngineOpen0")
            } finally {
                Reference.reachabilityFence(session)
            }
            return api to checkNotNull(handle.value)
        }

        private fun checked(code: Int, operation: String) {
            check(code == 0) { "$operation: Windows WFP ${Integer.toUnsignedString(code, 16)}" }
        }
    }

    override fun ensureOwnership() {
        if (scope == WfpScope.SIMPLE) return ensureSimpleSublayer()
        val arena = Arena()
        try {
            val provider = arena.memory(WfpAbi.PROVIDER_SIZE)
            WfpAbi.writeGuid(provider, 0, ProtectionPlan.PROVIDER_KEY)
            provider.setPointer(16, arena.text("LerNET protection"))
            provider.setPointer(24, arena.text("Persistent network policy owned by LerNET"))
            provider.setInt(32, 1)
            provider.setPointer(56, arena.text(ProtectionPlan.SERVICE_NAME))
            val providerCode = api.FwpmProviderAdd0(handle, provider, null)
            if (providerCode == 0x80320009.toInt()) {
                val existing = PointerByReference()
                checked(api.FwpmProviderGetByKey0(handle, arena.guid(ProtectionPlan.PROVIDER_KEY), existing), "FwpmProviderGetByKey0")
                try {
                    val value = checkNotNull(existing.value)
                    check(value.getInt(32) and 1 != 0 && value.getPointer(56)?.getWideString(0) == ProtectionPlan.SERVICE_NAME) {
                        "Поставщик защиты LerNET имеет другое имя службы или срок жизни; восстановите его явно"
                    }
                } finally {
                    api.FwpmFreeMemory0(existing)
                }
            } else {
                checked(providerCode, "FwpmProviderAdd0")
            }

            val sublayer = arena.memory(WfpAbi.SUBLAYER_SIZE)
            WfpAbi.writeGuid(sublayer, 0, ProtectionPlan.SUBLAYER_KEY)
            sublayer.setPointer(16, arena.text("LerNET protection"))
            sublayer.setInt(32, 1)
            sublayer.setPointer(40, arena.guid(ProtectionPlan.PROVIDER_KEY))
            sublayer.setShort(64, 0xffff.toShort())
            val sublayerCode = api.FwpmSubLayerAdd0(handle, sublayer, null)
            if (sublayerCode == 0x80320009.toInt()) {
                val existing = PointerByReference()
                checked(api.FwpmSubLayerGetByKey0(handle, arena.guid(ProtectionPlan.SUBLAYER_KEY), existing), "FwpmSubLayerGetByKey0")
                try {
                    val value = checkNotNull(existing.value)
                    check(
                        value.getInt(32) and 1 != 0 &&
                            value.getPointer(40)?.let(WfpAbi::readGuid) == ProtectionPlan.PROVIDER_KEY &&
                            value.getShort(64).toInt() and 0xffff == 0xffff
                    ) { "Подслой LerNET принадлежит другому поставщику" }
                } finally {
                    api.FwpmFreeMemory0(existing)
                }
            } else {
                checked(sublayerCode, "FwpmSubLayerAdd0")
            }
        } finally {
            Reference.reachabilityFence(arena)
        }
    }

    /** A sublayer without provider, created inside the dynamic session and removed with it. */
    private fun ensureSimpleSublayer() {
        val arena = Arena()
        try {
            val sublayer = arena.memory(WfpAbi.SUBLAYER_SIZE)
            WfpAbi.writeGuid(sublayer, 0, SimpleGuardPlan.SUBLAYER_KEY)
            sublayer.setPointer(16, arena.text("LerNET simple guard"))
            sublayer.setShort(64, 0xffff.toShort())
            val code = api.FwpmSubLayerAdd0(handle, sublayer, null)
            // Already present in this session after a previous transaction: reuse it.
            if (code != 0x80320009.toInt()) checked(code, "FwpmSubLayerAdd0")
        } finally {
            Reference.reachabilityFence(arena)
        }
    }

    override fun filters(): List<ProtectionFilter> {
        val enumeration = PointerByReference()
        checked(api.FwpmFilterCreateEnumHandle0(handle, null, enumeration), "FwpmFilterCreateEnumHandle0")
        val result = mutableListOf<ProtectionFilter>()
        try {
            var seen = 0
            while (true) {
                val count = readBatch(checkNotNull(enumeration.value), seen, result)
                seen += count
                if (count < 256) break
            }
        } finally {
            checked(api.FwpmFilterDestroyEnumHandle0(handle, checkNotNull(enumeration.value)), "FwpmFilterDestroyEnumHandle0")
        }
        return result
    }

    private fun readBatch(enumeration: Pointer, seen: Int, result: MutableList<ProtectionFilter>): Int {
        val entries = PointerByReference()
        val count = IntByReference()
        checked(api.FwpmFilterEnum0(handle, enumeration, 256, entries, count), "FwpmFilterEnum0")
        try {
            val size = count.value
            check(size in 0..256 && size <= 100_000 - seen) { "Windows вернула слишком большой набор фильтров" }
            if (size > 0) readPage(checkNotNull(entries.value), size, result)
            return size
        } finally {
            if (entries.value != null) api.FwpmFreeMemory0(entries)
        }
    }

    private fun readPage(entries: Pointer, count: Int, result: MutableList<ProtectionFilter>) {
        repeat(count) { index ->
            val filter = entries.getPointer(index * Native.POINTER_SIZE.toLong())
            ownedFilter(filter)?.let(result::add)
        }
    }

    private fun ownedFilter(value: Pointer): ProtectionFilter? {
        val provider = value.getPointer(WfpAbi.FILTER_PROVIDER_OFFSET)?.let(WfpAbi::readGuid)
        val sublayer = WfpAbi.readGuid(value, WfpAbi.FILTER_SUBLAYER_OFFSET)
        // Never trust a display name, file-local id list, or a provider key alone.
        if (provider != scope.providerKey || sublayer != scope.sublayerKey) return null
        val layerKey = WfpAbi.readGuid(value, WfpAbi.FILTER_LAYER_OFFSET)
        val layer = ProtectionLayer.entries.firstOrNull { it.key == layerKey }
        val action = value.getInt(WfpAbi.FILTER_ACTION_OFFSET)
        return ProtectionFilter(
            WfpAbi.readGuid(value), layer ?: ProtectionLayer.CONNECT_V4,
            if (action == 0x1001) ProtectionAction.BLOCK else ProtectionAction.PERMIT,
            0, listOfNotNull(WfpAbi.singleInterface(value)), disabled = value.getInt(32) and 0x20 != 0,
            providerKey = scope.providerKey ?: "",
            sublayerKey = scope.sublayerKey,
            persistent = value.getInt(32) and 1 != 0,
            compatible = layer != null && action in setOf(0x1001, 0x1002),
        )
    }

    override fun add(filter: ProtectionFilter) {
        require((filter.providerKey.ifEmpty { null }) == scope.providerKey && filter.sublayerKey == scope.sublayerKey)
        require(scope != WfpScope.SIMPLE || !filter.persistent) { "Простая защита не оставляет постоянных фильтров" }
        val arena = Arena()
        val appIds = mutableListOf<PointerByReference>()
        try {
            val memory = arena.memory(WfpAbi.FILTER_SIZE)
            WfpAbi.writeGuid(memory, 0, filter.key)
            memory.setPointer(16, arena.text("LerNET ${filter.action.name.lowercase()}"))
            memory.setInt(32, if (filter.persistent) 1 else 0) // Production TUN permits are added by the guardian's dynamic session.
            // Permits remain soft; blocks use the default hard action.
            memory.setPointer(WfpAbi.FILTER_PROVIDER_OFFSET, scope.providerKey?.let(arena::guid))
            WfpAbi.writeGuid(memory, WfpAbi.FILTER_LAYER_OFFSET, filter.layer.key)
            WfpAbi.writeGuid(memory, WfpAbi.FILTER_SUBLAYER_OFFSET, scope.sublayerKey)
            memory.setInt(WfpAbi.FILTER_WEIGHT_OFFSET, 4) // FWP_UINT64 contains a pointer, not an inline number.
            memory.setPointer(WfpAbi.FILTER_WEIGHT_OFFSET + 8, arena.long(filter.weight))
            memory.setInt(WfpAbi.FILTER_CONDITION_COUNT_OFFSET, filter.conditions.size)
            if (filter.conditions.isNotEmpty()) {
                val conditions = arena.memory(filter.conditions.size * WfpAbi.CONDITION_SIZE)
                filter.conditions.forEachIndexed { index, condition ->
                    writeCondition(conditions.share(index * WfpAbi.CONDITION_SIZE), condition, arena, appIds)
                }
                memory.setPointer(WfpAbi.FILTER_CONDITIONS_OFFSET, conditions)
            }
            memory.setInt(WfpAbi.FILTER_ACTION_OFFSET, if (filter.action == ProtectionAction.BLOCK) 0x1001 else 0x1002)
            checked(api.FwpmFilterAdd0(handle, memory, null, LongByReference()), "FwpmFilterAdd0")
        } finally {
            appIds.forEach(api::FwpmFreeMemory0)
            Reference.reachabilityFence(arena)
        }
    }

    private fun writeCondition(value: Pointer, condition: ProtectionCondition, arena: Arena, appIds: MutableList<PointerByReference>) {
        if (condition !is ProtectionCondition.Application) return WfpAbi.writeCondition(value, condition, arena::memory)
        val result = PointerByReference()
        checked(api.FwpmGetAppIdFromFileName0(WString(condition.path), result), "FwpmGetAppIdFromFileName0")
        appIds += result
        WfpAbi.writeGuid(value, 0, "d78e1e87-8644-4ea5-9437-d809ecefc971")
        value.setInt(16, WfpAbi.MATCH_EQUAL)
        value.setInt(24, 12)
        value.setPointer(32, checkNotNull(result.value))
    }

    override fun delete(key: String) {
        checked(api.FwpmFilterDeleteByKey0(handle, WfpAbi.guid(key)), "FwpmFilterDeleteByKey0")
    }
    override fun begin() {
        checked(api.FwpmTransactionBegin0(handle, 0), "FwpmTransactionBegin0")
    }
    override fun commit() {
        checked(api.FwpmTransactionCommit0(handle), "FwpmTransactionCommit0")
    }
    override fun abort() {
        checked(api.FwpmTransactionAbort0(handle), "FwpmTransactionAbort0")
    }
    override fun close() {
        checked(api.FwpmEngineClose0(handle), "FwpmEngineClose0")
    }

    private class Arena {
        private val references = mutableListOf<Memory>()
        fun memory(size: Long): Memory = Memory(size).also {
            it.clear()
            references += it
        }
        fun text(text: String): Memory = memory((text.length + 1) * 2L).also { it.setWideString(0, text) }
        fun guid(text: String): Memory = memory(16).also { WfpAbi.writeGuid(it, 0, text) }
        fun long(value: Long): Memory = memory(8).also { it.setLong(0, value) }
    }
}
