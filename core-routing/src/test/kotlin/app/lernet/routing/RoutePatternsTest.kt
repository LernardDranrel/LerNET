package app.lernet.routing

import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicySimulationInput
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RoutePatternsTest {
    private val domain = ConditionBlock(ConditionKind.DOMAIN, listOf("FIRST.site."))

    @Test fun canonicalEditsKeepOrderAndRejectPartialPastesOrConflictingSigns() {
        val batch = RoutePatterns.review(domain, "first.site, Пример.РФ\n*.Corp.Example\n!mail.examPle")
        assertThat(batch.ready).isTrue()
        assertThat(batch.duplicates).isEqualTo(1)
        assertThat(batch.additions).containsExactly("xn--e1afmkfd.xn--p1ai", "*.corp.example", "!mail.example").inOrder()
        val invalid = RoutePatterns.review(domain, "good.example\n*.a.b\nhttps://person:token@private.example/x\nlast.example")
        assertThat(invalid.line).isEqualTo(3)
        assertThat(invalid.additions).isEmpty()
        assertThat(invalid.problem).isEqualTo(RoutePatterns.Problem.MALFORMED)
        val conflict = RoutePatterns.review(domain, "new.example,!FIRST.SITE")
        assertThat(conflict.problem).isEqualTo(RoutePatterns.Problem.CONFLICT)
        assertThat(conflict.additions).isEmpty()
        assertThat(RoutePatterns.review(domain, "First.site", exclude = true, edit = 0, subdomains = true).additions)
            .containsExactly("!*.first.site")
        assertThat(RoutePatterns.review(domain, "two.example,one.example", edit = 0).problem)
            .isEqualTo(RoutePatterns.Problem.TOO_MANY)
        assertThat(RoutePatterns.review(domain, "*,incomplete.example").ready).isFalse()
        assertThat(RoutePatterns.review(domain, "!", subdomains = true).ready).isFalse()
        assertThat(RoutePatterns.review(domain, "first.site").ready).isFalse()
    }

    @Test fun extractingOnlyTheHostRequiresAnUnambiguousHttpAddress() {
        assertThat(RoutePatterns.suggestedHost("https://person:secret@Пример.РФ:443/box?session=token#view"))
            .isEqualTo("xn--e1afmkfd.xn--p1ai")
        assertThat(RoutePatterns.suggestedHost("cafe.example:80/public")).isEqualTo("cafe.example")
        for (text in listOf(
            "https://a@b@c.test/", "http://host.test:0", "//unsafe.example", "http://✦.example:65536",
            "ssh://key@example.com", "me@host.example/password", "https://127.0.0.1/",
            "https://[::1]/", "https://one.example/\nhttps://two.example", "https://a.test\\@example.com"
        )) {
            assertThat(RoutePatterns.suggestedHost(text)).isNull()
        }
    }

    @Test fun aRedirectOrAddressInsideTheQueryNeverReplacesTheOriginalHost() {
        for (link in listOf(
            "cafe.example/login?next=https://other.example/private",
            "cafe.example?mail=user@other.example", "cafe.example#https://other.example/",
            "HTTPS://cafe.example:443/login?next=http://other.example/"
        )) {
            assertThat(RoutePatterns.suggestedHost(link)).isEqualTo("cafe.example")
            assertThat(RoutePatterns.review(domain, link).ready).isFalse()
        }
        for (link in listOf("user@cafe.example:443/", "http://bad@one@example.com/a", "file://origin.example/")) {
            assertThat(RoutePatterns.suggestedHost(link)).isNull()
        }
    }

    @Test fun aNumericAddressCannotBecomeADomainAfterUnicodeNormalization() {
        for (link in listOf("https://１２７。０。０。１/a", "http://10．0．0．1:80/", "127.0.0.1./")) {
            assertThat(RoutePatterns.suggestedHost(link)).isNull()
        }
        assertThat(RoutePatterns.suggestedHost("https://１２７。example/path")).isEqualTo("127.example")
    }

    @Test fun packagesAndExecutableNamesUseTheSameContractAsTheCompiler() {
        fun accepted(kind: ConditionKind, value: String, valid: Boolean) {
            val block = ConditionBlock(kind, listOf(value))
            assertThat(RouteCompiler.validateConditions("demo", RuleConditions(blocks = listOf(block))).isEmpty()).isEqualTo(valid)
            assertThat(RoutePatterns.review(ConditionBlock(kind), value).ready).isEqualTo(valid)
        }
        accepted(ConditionKind.PROCESS, "!My Work, Ltd.exe", true)
        accepted(ConditionKind.PROCESS, "C:..\\name.exe", false)
        val file = "C:\\Program Files\\name.exe"
        assertThat(RoutePatterns.review(ConditionBlock(ConditionKind.PROCESS), file).ready).isFalse()
        assertThat(RoutePatterns.review(ConditionBlock(ConditionKind.PROCESS), file, exactFile = true).ready).isTrue()
        accepted(ConditionKind.PROCESS, "*.exe", false)
        accepted(ConditionKind.PROCESS, "client.exe.", false)
        accepted(ConditionKind.PROCESS, "a".repeat(256), false)
        assertThat(RoutePatterns.processFileName("!Archive 2.exe")).isTrue()
        assertThat(RoutePatterns.processFileName("C:\\Work\\client.exe")).isFalse()
        assertThat(RoutePatterns.processFileName("name\napp")).isFalse()
        assertThat(RoutePatterns.processFileName("a".repeat(255))).isTrue()
        accepted(ConditionKind.APP, "!com.example.App_1", true)
        accepted(ConditionKind.APP, "android", true)
        accepted(ConditionKind.APP, "com..example", false)
        assertThat(RoutePatterns.select(listOf("!app.example", "app.other"), "app.example")).containsExactly("app.other")
        assertThat(RoutePatterns.select(listOf("name.exe", "!NAME.EXE"), "Name.exe", ignoreCase = true)).isEmpty()
    }

    @Test fun matchingAFileRequiresTheObservedPathAndNeverWidensAnExactFileToAnotherCopy() {
        val path = "C:\\Program Files\\Work\\Agent.exe"
        val other = "D:\\Testing\\Agent.exe"
        val remote = "\\\\fileserver\\team\\Agent.exe"
        fun conditions(vararg values: String) = RuleConditions(
            blocks = listOf(ConditionBlock(ConditionKind.PROCESS, values.toList(), processFiles = true))
        )
        val exact = conditions(path)
        assertThat(RouteCompiler.validateConditions("demo", exact)).isEmpty()
        val native = ConditionJson.of(exact)
        assertThat(native.keys).containsExactly("process_path")
        assertThat(ConditionCodec.decodeStrict(ConditionCodec.encode(exact))).isEqualTo(exact)
        val legacy = ConditionCodec.project(exact)
        assertThat(ConditionCodec.decode(ConditionCodec.encode(exact), legacy)).isEqualTo(exact)
        assertThat(RouteCompiler.validateConditions("demo", ConditionCodec.fromMatch(legacy))).isNotEmpty()
        val manual = ConditionBlock(ConditionKind.PROCESS).withReviewedPatterns(listOf(path))
        assertThat(manual).isEqualTo(exact.blocks.single())
        assertThat(manual.withReviewedPatterns(listOf("Agent.exe")).processFiles).isFalse()
        assertThat(ConditionCodec.encode(ConditionCodec.fromMatch(legacy))).doesNotContain("processFiles")
        assertThat(RoutePatterns.processPath(remote)).isTrue()
        for (invalid in listOf(
            "D:Agent.exe", "C:\\", "C:\\..\\file.exe", "C:\\file.*", "C:\\a:b.exe",
            "\\\\?\\C:\\file.exe", "\\\\.\\pipe\\file", "\\\\server\\name", "a\\b", "C:\\Apps\\..\\x.exe"
        )) {
            assertThat(RoutePatterns.processPath(invalid)).isFalse()
            assertThat(RouteCompiler.validateConditions("demo", conditions(invalid))).isNotEmpty()
        }
        fun match(rule: RuleConditions, target: String?) = PolicyFlowMatcher.match(
            ConditionJson.of(rule),
            PolicySimulationInput().withWindowsProcess(target)
        ).result
        assertThat(match(exact, path)).isEqualTo(PolicyMatchResult.MATCH)
        assertThat(match(exact, other)).isEqualTo(PolicyMatchResult.NO_MATCH)
        assertThat(match(exact, path.lowercase())).isEqualTo(PolicyMatchResult.NO_MATCH)
        assertThat(match(exact, "Agent.exe")).isEqualTo(PolicyMatchResult.UNKNOWN)
        assertThat(match(conditions("!$path"), "Agent.exe")).isEqualTo(PolicyMatchResult.UNKNOWN)
        assertThat(match(conditions("!$path"), other)).isEqualTo(PolicyMatchResult.MATCH)
        assertThat(match(conditions("Agent.exe"), other)).isEqualTo(PolicyMatchResult.MATCH)
        assertThat(match(conditions("other.exe", path), "other.exe")).isEqualTo(PolicyMatchResult.MATCH)
        assertThat(match(conditions("other.exe", path), path)).isEqualTo(PolicyMatchResult.MATCH)
        assertThat(match(conditions("other.exe", path), other)).isEqualTo(PolicyMatchResult.NO_MATCH)
        assertThat(match(conditions("other.exe", path), null)).isEqualTo(PolicyMatchResult.UNKNOWN)
    }

    @Test fun explicitlySeparatingExceptionsExcludesBothWithoutRewritingAnotherJoin() {
        val exceptions = domain.copy(values = listOf("!one.example", "!two.example"))
        val only = RuleConditions(blocks = listOf(exceptions))
        val both = requireNotNull(only.withAllExclusions(0))
        assertThat(both.join).isEqualTo(MatchJoin.AND)
        fun check(c: RuleConditions, host: String) =
            PolicyFlowMatcher.match(ConditionJson.of(c), PolicySimulationInput(domain = host)).result
        for (host in listOf("one.example", "two.example")) {
            assertThat(check(only, host)).isEqualTo(PolicyMatchResult.MATCH)
            assertThat(check(both, host)).isEqualTo(PolicyMatchResult.NO_MATCH)
        }
        assertThat(check(both, "three.example")).isEqualTo(PolicyMatchResult.MATCH)
        val tcp = ConditionBlock(ConditionKind.NETWORK, listOf("tcp"))
        assertThat(RuleConditions(MatchJoin.OR, listOf(tcp, exceptions)).withAllExclusions(1)).isNull()
        val mixed = domain.copy(values = listOf("*.example", "store.local", "!one.example"))
        val split = requireNotNull(RuleConditions(MatchJoin.AND, listOf(tcp, mixed)).withAllExclusions(1))
        assertThat(split.blocks.first()).isEqualTo(tcp)
        assertThat(split.blocks[1].values).containsExactly("*.example", "store.local")
        assertThat(split.blocks.last().values).containsExactly("!one.example")
    }
}
