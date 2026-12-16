package app.lernet.desktop

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionJson
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.RouteParents
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

class DesktopRouteTreeTest {
    @Test fun boardConnectionsPreserveFallbacksAndRefuseLoopsDetachedBranchesAndStaleSockets() {
        val root = rule("top")
        val nested = rule("child", root.id).copy(pipeName = "Офис", action = "PROXY")
        val fallback = rule("otherwise", root.id, 1).copy(domains = emptyList(), action = "DIRECT")
        val other = rule("node:other", null, 1)
        val parked = rule("parked", RouteTree.ORPHAN)
        val rest = rule("rest", null, 2).copy(domains = emptyList())
        val rules = listOf(root, nested, fallback, other, parked, rest)
        val draft = DesktopRouteDraft(rules, rules, emptyMap(), emptyMap())
        val channels = setOf("Офис", "Работа")
        val plan = DesktopWirePlan(draft, channels, nested.id)
        assertThat(plan.inputs.keys).containsExactly("channel:Работа", "node:node:other")
        val reparent = checkNotNull(plan.request("node:node:other"))
        val move = reparent.edit(draft, channels)
        assertThat(move.error).isNull()
        assertThat(move.rules.first { it.id == other.id }.parentId).isEqualTo(nested.id)
        assertThat(move.rules.first { it.id == nested.id }.pipeName).isEmpty()
        assertThat(move.rules.single { it.parentId == nested.id && DesktopRouteTree.isElse(it) }.pipeName).isEqualTo("Офис")
        val socket = checkNotNull(plan.request("channel:Работа"))
        assertThat(socket.unplug).isEqualTo("Офис")
        assertThat(socket.edit(draft, channels).rules.first { it.id == nested.id }.pipeName).isEqualTo("Работа")
        assertThat(socket.edit(draft, setOf("Офис")).error).isNotNull()
        assertThat(socket.edit(draft.copy(rules = move.rules), channels).error).isNotNull()
        assertThat(reparent.edit(draft.copy(rules = rules - other), channels).error).isNotNull()
        assertThat(DesktopWirePlan(draft, channels, root.id).inputs.keys).containsExactly("node:node:other")
        assertThat(DesktopWirePlan(draft, channels, null).inputs.keys).containsExactly(nested.id)
        assertThat(DesktopWirePlan(draft, channels, parked.id).inputs).isEmpty()
    }

    @Test fun anExistingWireIsIdentifiedByItsTwoEndsAndACurrentBoard() {
        val root = rule("node:top").copy(action = "BLOCK")
        val nested = rule("channel:x", root.id).copy(pipeName = "Офис", action = "PROXY", title = "Выход")
        val fallback = rule("otherwise", root.id, 1).copy(domains = emptyList(), action = "DIRECT")
        val parked = rule("parked", RouteTree.ORPHAN).copy(pipeName = "Офис")
        val rest = rule("rest", null, 2).copy(domains = emptyList())
        val rules = listOf(root, nested, fallback, parked, rest)
        val draft = DesktopRouteDraft(rules, rules, emptyMap(), emptyMap())
        val channels = setOf("Офис")
        val plan = DesktopWirePlan(draft, channels, root.id)
        assertThat(plan.existing.values.map { it.row.id }).containsExactly(
            "branch:node:top", "branch:channel:x", "pipe:channel:x", "branch:otherwise", "branch:rest"
        )
        val wire = plan.existing.values.single { it.channel != null }
        val unplug = requireNotNull(plan.disconnect(wire))
        assertThat(unplug.unplug).isEqualTo("Офис")
        assertThat(unplug.detail).contains("channel:x.example")
        assertThat(plan.disconnect(wire.copy(ends = wire.ends.second to wire.ends.first))).isNull()
        assertThat(unplug.edit(draft, emptySet()).error).isNotNull()
        val newer = draft.copy(rules = rules.map { if (it.id == nested.id) it.copy(enabled = false) else it })
        assertThat(unplug.edit(newer, channels).rules).isEqualTo(newer.rules)
        assertThat(unplug.edit(newer, channels).error).isNotNull()
        val changed = unplug.edit(draft, channels)
        assertThat(changed.rules).isEqualTo(rules.map { if (it.id == nested.id) it.copy(pipeName = "") else it })
        assertThat(changed.error).isNull()
        val branch = requireNotNull(plan.disconnect(plan.existing.values.single { it.node == root }))
        val removed = branch.edit(draft, channels).rules
        assertThat(removed.single { it.id == root.id }.parentId).isEqualTo(RouteTree.ORPHAN)
        assertThat(removed.single { it.id == nested.id }.parentId).isEqualTo(root.id)
        assertThat(DesktopWirePlan(draft.copy(rules = removed), channels, null).existing.values.map { it.node }).containsExactly(
            rest.copy(sortIndex = 0)
        )
        val tail = requireNotNull(plan.disconnect(plan.existing.values.single { it.node == fallback }))
        val left = tail.edit(draft, channels).rules
        val replacement = left.single { it.parentId == root.id && DesktopRouteTree.isElse(it) }
        assertThat(replacement.action).isEqualTo("BLOCK")
        assertThat(tail.detail).contains(actionLabelDesktop(replacement))
        assertThat(left.single { it.id == fallback.id }.parentId).isEqualTo(RouteTree.ORPHAN)
        assertThat(left.single { it.id == fallback.id }.action).isEqualTo("DIRECT")
        assertThat(tail.edit(draft, channels).rules).isEqualTo(left)
        val reattached = DesktopRouteTree.place(left, fallback.id, root.id, replacement.id)
        assertThat(reattached.error).isNull()
        assertThat(reattached.rules.single { it.id == fallback.id }.parentId).isEqualTo(root.id)
        assertThat(reattached.rules.single { it.id == replacement.id }.parentId).isEqualTo(RouteTree.ORPHAN)
    }

    @Test fun legacyExcludedSuffixRetainsItsPolarityInTheExecutableRule() {
        val source = rule("except").copy(
            domains = emptyList(),
            domainSuffixes = listOf("!example.org", "*.test.example")
        )
        val compiled = DesktopRouteTree.executableRules(listOf(source), "default").first()
        val domains = requireNotNull(compiled.conditions).blocks.single { it.kind == ConditionKind.DOMAIN }
        assertThat(domains.values).containsExactly("!*.example.org", "*.test.example").inOrder()
    }

    @Test fun sharedNamedChannelHasOneEntryWithBothSources() {
        val rules = listOf(
            rule("left").copy(pipeName = "office"),
            rule("parent", sort = 1),
            rule("right", parent = "parent").copy(pipeName = "office"),
            rule("inactive", sort = 2).copy(action = "DIRECT", pipeName = "office"),
        )
        val channels = namedChannelSources(rules, "profile")
        assertThat(channels.keys).containsExactly("office")
        assertThat(channels.getValue("office").map { it.id }).containsExactly("left", "right").inOrder()
    }

    @Test fun profileDropReordersAndMovesIntoOneLevelFolder() {
        val directory = Files.createTempDirectory("lernet-profile-drop")
        val profiles = listOf("a", "b", "c").map { id ->
            StoredProfile(id, id, "JSON", emptyList(), "")
        }
        val store = DesktopStore(directory)
        store.save(StoredState(profiles = profiles, groups = listOf(StoredGroup("folder", "Семья"))))
        val controller = DesktopController(store)
        try {
            controller.library.dropProfile("c", "a", null, false)
            assertThat(controller.state.value.saved.profiles.map { it.id }).containsExactly("c", "a", "b").inOrder()
            assertThat(controller.state.value.saved.groups.map { it.id }).contains("folder")
            controller.library.dropProfile("a", null, "folder", false)
            assertThat(controller.state.value.message).isEmpty()
            assertThat(controller.state.value.saved.profiles.single { it.id == "a" }.groupId).isEqualTo("folder")
            controller.library.setGroup("b", "folder")
            assertThat(controller.state.value.saved.profiles.single { it.id == "b" }.groupId).isEqualTo("folder")
            assertThat(DesktopStore(directory).load().profiles.single { it.id == "b" }.groupId).isEqualTo("folder")
            controller.library.duplicateProfile("a")
            assertThat(controller.state.value.saved.profiles.count { it.groupId == "folder" }).isEqualTo(3)
        } finally {
            controller.close()
        }
    }

    private fun rule(id: String, parent: String? = null, sort: Int = 0) = StoredRule(
        id = id, profileId = "profile", parentId = parent, sortIndex = sort,
        domains = listOf("$id.example"),
    )

    @Test fun switchingToAnActionParksTheCompleteForkAndCanRestoreItInOnePiece() {
        val root = rule("work").copy(title = "Офис")
        val nested = listOf(
            rule("files", "work"), rule("chat", "files"),
            StoredRule("fallback", "profile", "work", 1, pipeName = "Резерв"),
            StoredRule("private", "profile", "files", 1, action = "BLOCK")
        )
        val all = listOf(root, StoredRule("other", "profile", sortIndex = 1)) + nested
        val direct = root.copy(action = "DIRECT")
        fun change(before: StoredRule = root, after: StoredRule = direct, keep: Boolean = true) =
            DesktopRouteTree.replaceFork(all, before, after, keep)
        assertThat(change(before = root.copy(title = "Устаревший")).rules).isEqualTo(all)
        assertThat(change(after = direct.copy(parentId = "chat")).rules).isEqualTo(all)
        assertThat(change(keep = false).rules.map { it.id }).containsExactly("work", "other")
        val next = change()
        assertThat(next.error).isNull()
        val spare = next.rules.single { it.parentId == RouteTree.ORPHAN }
        assertThat(spare.title).isEqualTo(root.title)
        assertThat(next.rules.single { it.id == root.id }).isEqualTo(direct)
        val restored = DesktopRouteTree.place(next.rules, spare.id, null)
        assertThat(restored.error).isNull()
        assertThat(restored.rules.single { it.id == "files" }.parentId).isEqualTo(spare.id)
        assertThat(restored.rules.single { it.id == "fallback" }.pipeName).isEqualTo("Резерв")
        assertThat(restored.rules.single { it.id == "private" }.action).isEqualTo("BLOCK")
        assertThat(restored.rules.single { it.id == "chat" }.parentId).isEqualTo("files")
    }

    @Test fun savingPriorityMovesRuleWithoutChangingItsConditions() {
        val first = rule("a", sort = 0)
        val second = rule("b", sort = 1)
        val fallback = StoredRule("else", "profile", sortIndex = 2, title = "Иначе")
        val saved = DesktopRouteTree.save(listOf(first, second, fallback), second.copy(sortIndex = 0))
        assertThat(saved.error).isNull()
        assertThat(DesktopRouteTree.siblings(saved.rules, "profile", null).map { it.id })
            .containsExactly("b", "a", "else").inOrder()
        assertThat(saved.rules.single { it.id == "b" }.domains).containsExactly("b.example")
    }

    @Test fun listAndSchemeUseSameSavedTree() {
        val parent = rule("parent")
        val root = DesktopRouteTree.save(emptyList(), parent)
        assertThat(root.error).isNull()
        assertThat(
            DesktopRouteTree.siblings(root.rules, "profile", null).map {
                it.id
            }
        ).containsExactly("parent", root.rules.last().id).inOrder()

        val child = rule("child", "parent")
        val nested = DesktopRouteTree.save(root.rules, child)
        assertThat(nested.error).isNull()
        assertThat(DesktopRouteTree.siblings(nested.rules, "profile", "parent").size).isEqualTo(2)
        assertThat(nested.rules.count(DesktopRouteTree::isElse)).isEqualTo(2)

        val deleted = DesktopRouteTree.delete(nested.rules, "parent")
        assertThat(deleted.rules.none { it.id == "parent" || it.id == "child" }).isTrue()
        assertThat(deleted.rules.size).isEqualTo(1)
    }

    @Test fun directLeafBecomesForkAndKeepsItsOutcomeInElse() {
        val parent = rule("parent").copy(action = "DIRECT")
        val root = DesktopRouteTree.save(emptyList(), parent).rules
        val nested = DesktopRouteTree.save(root, rule("child", "parent"))
        assertThat(nested.error).isNull()
        val fallback = DesktopRouteTree.siblings(nested.rules, "profile", "parent").last()
        assertThat(DesktopRouteTree.isElse(fallback)).isTrue()
        assertThat(fallback.action).isEqualTo("DIRECT")
        assertThat(nested.rules.single { it.id == "parent" }.action).isEqualTo("DIRECT")
    }

    @Test fun namedPipeBecomesForkAndItsElseKeepsThePipe() {
        val parent = rule("parent").copy(pipeName = "office")
        val root = DesktopRouteTree.save(emptyList(), parent).rules
        val nested = DesktopRouteTree.save(root, rule("child", "parent"))
        assertThat(nested.error).isNull()
        assertThat(nested.rules.single { it.id == "parent" }.pipeName).isEmpty()
        assertThat(DesktopRouteTree.siblings(nested.rules, "profile", "parent").last().pipeName).isEqualTo("office")
    }

    @Test fun otherwiseBranchCanExpandWithoutLosingItsFormerOutcome() {
        val base = DesktopRouteTree.save(emptyList(), rule("ordinary")).rules
        val outerElse = base.single(DesktopRouteTree::isElse).copy(action = "DIRECT", pipeName = "fallback")
        val configured = base.map { if (it.id == outerElse.id) outerElse else it }
        val expanded = DesktopRouteTree.save(configured, rule("nested", outerElse.id))
        assertThat(expanded.error).isNull()
        assertThat(expanded.rules.single { it.id == outerElse.id }.pipeName).isEmpty()
        val innerElse = DesktopRouteTree.siblings(expanded.rules, "profile", outerElse.id).last()
        assertThat(DesktopRouteTree.isElse(innerElse)).isTrue()
        assertThat(innerElse.action).isEqualTo("DIRECT")
        assertThat(innerElse.pipeName).isEqualTo("fallback")
    }

    @Test fun deletingTheOnlyNestedOtherwiseRestoresTheActualOutcomeToItsParent() {
        val parent = rule("parent").copy(pipeName = "Рабочий канал")
        val flat = DesktopRouteTree.save(emptyList(), parent).rules
        val branched = DesktopRouteTree.save(flat, rule("child", "parent")).rules
        val sole = DesktopRouteTree.delete(branched, "child").rules
        val fallback = sole.single { it.parentId == parent.id }
        val restored = DesktopRouteTree.delete(sole, fallback.id)
        assertThat(restored.error).isNull()
        assertThat(restored.rules).containsExactlyElementsIn(flat)
    }

    @Test fun aCopyOfAnEntireBranchHasNewKeysAndIndependentDescendants() {
        val root = DesktopRouteTree.save(emptyList(), rule("root").copy(title = "Офис", pipeName = "Канал")).rules
        val source = DesktopRouteTree.save(root, rule("inside", "root").copy(action = "DIRECT")).rules
        val deeper = DesktopRouteTree.save(source, rule("final", "inside").copy(action = "BLOCK")).rules
        val copy = checkNotNull(DesktopRouteTree.duplicate(deeper, "root"))
        val result = DesktopRouteTree.save(deeper + copy.children, copy.root)
        assertThat(result.error).isNull()
        val rows = result.rules
        assertThat(rows.map { it.id }).containsNoDuplicates()
        assertThat(copy.children.map { it.id }).containsNoneIn(deeper.map { it.id })
        assertThat(copy.children).hasSize(4)
        assertThat(copy.children.single { it.parentId == copy.root.id && DesktopRouteTree.isElse(it) }.pipeName).isEqualTo("Канал")
        assertThat(copy.children.single { it.action == "BLOCK" }.domains).containsExactly("final.example")
        val removed = DesktopRouteTree.delete(rows, copy.root.id)
        assertThat(removed.error).isNull()
        assertThat(removed.rules).containsExactlyElementsIn(deeper)
    }

    @Test fun parentDirectoryRejectsCyclesDetachedSubtreesAndDepthOverflowBeforeEditing() {
        val conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("private.example"))))
        fun row(id: String, above: String?) = RouteParent(id, above, 0, "Работа", false, conditions)
        val rows = (1..64).map { n -> row("n$n", if (n == 1) null else "n" + (n - 1)) } +
            listOf(row("orphaned", "orphan"), row("nested", "orphaned"), row("moving", null), row("child", "moving"))
        val directory = RouteParents(rows, "moving")
        assertThat(directory.choices.map { it.rule.id }).containsExactlyElementsIn((1..62).map { "n$it" }).inOrder()
        assertThat(directory.choices.all { it.matches("PRIVATE.example") }).isTrue()
        val top = (1..64).map { n -> rule("n$n", if (n == 1) null else "n" + (n - 1)) }
        val invalid = DesktopRouteTree.save(top, rule("n65", "n64"))
        assertThat(invalid.error).contains("64")
        assertThat(invalid.rules).isEqualTo(top)
    }

    @Test fun detachedBranchesAreEditableAndCanReturnWithoutMergingOrLosingAPreviousFallback() {
        val root = DesktopRouteTree.save(emptyList(), rule("node").copy(action = "DIRECT")).rules
        val source = DesktopRouteTree.save(root, rule("inner", "node").copy(action = "BLOCK")).rules
        val parked = DesktopRouteTree.detach(source, "node")
        assertThat(parked.error).isNull()
        val waiting = parked.rules.single { it.id == "node" }
        assertThat(waiting.parentId).isEqualTo("orphan")
        val edited = DesktopRouteTree.save(parked.rules, waiting.copy(title = "Отключено"))
        assertThat(edited.error).isNull()
        val program = RouteCompiler.compile(DesktopRouteTree.executableRules(edited.rules, "fallback"))
        assertThat(program.isValid).isTrue()
        assertThat(program.rules).isEmpty()
        assertThat(DesktopRouteTree.place(edited.rules, "node", "inner").error).isNotNull()
        val restored = DesktopRouteTree.place(edited.rules, "node", null)
        assertThat(restored.error).isNull()
        assertThat(restored.rules).containsExactlyElementsIn(source.map { if (it.id == "node") it.copy(title = "Отключено") else it })
        val before = source.single { it.parentId == "node" && DesktopRouteTree.isElse(it) }
        val spare = before.copy(id = "spare", action = "BLOCK", parentId = "orphan")
        val inventory = source + spare
        assertThat(DesktopRouteTree.place(inventory, spare.id, "node", "stale").rules).isEqualTo(inventory)
        val exchanged = DesktopRouteTree.place(inventory, spare.id, "node", before.id)
        assertThat(exchanged.error).isNull()
        assertThat(exchanged.rules.single { it.id == before.id }.parentId).isEqualTo("orphan")
        assertThat(exchanged.rules.single { it.id == spare.id }.parentId).isEqualTo("node")
        assertThat(DesktopRouteTree.delete(exchanged.rules, before.id).rules.map { it.id }).doesNotContain(before.id)
    }

    @Test fun dragReordersOnlyWithinSiblingLevel() {
        val roots = DesktopRouteTree.save(DesktopRouteTree.save(emptyList(), rule("a")).rules, rule("b", sort = 1)).rules
        val moved = DesktopRouteTree.reorder(roots, "b", "a", after = false)
        assertThat(DesktopRouteTree.siblings(moved.rules, "profile", null).map { it.id }.first()).isEqualTo("b")
        val withChild = DesktopRouteTree.save(moved.rules, rule("child", "a")).rules
        val ignored = DesktopRouteTree.reorder(withChild, "child", "b", after = false)
        assertThat(ignored.rules).isEqualTo(withChild)
    }

    @Test fun rejectsCyclesAndKeepsOtherwiseLast() {
        val first = DesktopRouteTree.save(emptyList(), rule("first")).rules
        val second = DesktopRouteTree.save(first, rule("second", sort = 1)).rules
        val elseRule = second.single(DesktopRouteTree::isElse)
        assertThat(DesktopRouteTree.siblings(second, "profile", null).last().id).isEqualTo(elseRule.id)
        assertThat(DesktopRouteTree.move(second, elseRule.id, -1).error).isNotNull()

        val withChild = DesktopRouteTree.save(second, rule("child", "first")).rules
        assertThat(DesktopRouteTree.save(withChild, withChild.first { it.id == "first" }.copy(parentId = "child")).error)
            .contains("самого себя")
    }

    @Test fun joinsWindowsProcessesWithOtherConditions() {
        val blocks = listOf(
            ConditionBlock(ConditionKind.DOMAIN, listOf("example.com")),
            ConditionBlock(ConditionKind.PROCESS, listOf("browser.exe")),
        )
        val and = ConditionJson.of(RuleConditions(MatchJoin.AND, blocks)).toString()
        val or = ConditionJson.of(RuleConditions(MatchJoin.OR, blocks)).toString()
        assertThat(and).contains("process_name")
        assertThat(and).doesNotContain("\"mode\":\"or\"")
        assertThat(or).contains("\"mode\":\"or\"")
    }
}
