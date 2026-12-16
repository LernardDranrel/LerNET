"""Index where to look for visible surfaces and controls. This is not a test result."""
import argparse
import bisect
import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULES = {"app": "Android", "core-ui": "Compose", "desktop-app": "Windows"}
GROUPS = {
    "input": "BasicTextField HostTextField TextField OutlinedTextField InstrumentField InstrumentSearch PatternChipField RuleTitleField SimulationField SimulationAddressField MapSearch RuleBranchSearch ImportInput ImportName NamedConnectionField PatternInput QuickSearchInput",
    "number": "InstrumentNumberField Ipv4Drum DnsIpv4Field HealthValueField NetworkHostField PortInput PrefixInput RecoveryNumber GroupSeconds Ipv4Part",
    "toggle": "Checkbox Switch InstrumentToggleRow InstrumentSwitch InstrumentCheck InstrumentCheckbox RadioButton FilterChip Slider SettingsSwitch SettingsSwitchRow InstrumentRadio ExportSwitch GateSwitch WorkspaceModeSwitch InstrumentDisclosure InstrumentCheckLine InstrumentRadioLine AppChoiceRow BoostToggle DnsSourceSwitch ExpertEventsSwitch ExpertToggle PanelToggle SecurityToggle BootRestoreRow ExpertCheckRow RuleCheckLine EdgeAlertSetting PolicyParentField",
    "selector": "InstrumentChoice InstrumentTabs InstrumentSelector LerSegmented InstrumentJackRow AppModeTabs DesktopModeTabs ProfileSelector ExpertTargetSelector ChoiceField ScopePicker FallbackSelector CountryPicker AppSelectionField AppSelectionTabs SegmentedButton HomeModeSelector ExpertSelect CopyChoice CountryChoice NetworkInterfaceSelector PolicyChoice ProfileChoice RadioKey SegmentedChoice SimulationChoice LibraryFilterKey ImportSourceKeys ImportModeKeys DesktopCassetteChooser ProfileExitChooser ExpertTemplatePicker ProfileDnsChoices ProfileNameAndMode SettingsRunMode SiteReservePicker ActionChips BranchSelection ProxyModeChips CountryPickerDialog ChoiceSheet ExpertApplicationPicker PrivateNetworkPicker ProcessPickerDialog ComparisonFilters FindingFilters TapeScope ExistingWirePicker FlowDetailTabs ParentChips PolicyScopePicker RecordedFlowPicker RouteOwnerPicker RouteParentPicker SimSlotPicker WireInputPicker WindowsProgramPicker",
    "dialog": "AlertDialog Dialog ModalBottomSheet InstrumentSheet InstrumentDialog InstrumentMenu DropdownMenu ModalDrawerSheet DesktopSideSheet FileDialog ExpertFormDialog FolderConnectionDialog BoostReport ExpertChannelEditor ExpertExternalExitEditor RouteRuleEditor InstrumentWindow ArchiveReviewDialog BoostFolderDialog BoostServiceDialog BoostTrafficDialog BoostMinuteReport BoostRecentDialog ChannelDetailsDialog DeleteNodeDialog EdgeBreakDialog EvidenceSheet ExitSessionDialog ExpertDnsDialog ExpertModal ExpertConfirm HopCardsSheet ImportDialog InstalledAppDialog ModeChangeDialog MoveProfileDialog NameDialog NameplateDialog ObservationIpConsent PatchBayDialog PcbPacketDialog PendingCrashDialog ProfileConflictDialog ProfileDnsDialog RemoveLibraryFolder RemoveLibraryItem ReportContentsDialog RouteDecisionDialog RouteEditorModal RouteSchemeDialog RuleEditorDialog RuleEditorSheet SavedRoutesDialog SchemaHelpSheet SessionHistoryDialog SwitchConfirmSheet TrafficCompareDialog TrafficSummaryDialog ValueDialog PendingModeChange AndroidUpdatePrompt DesktopUpdatePrompt BoostExitDetails ProfileJsonReader ArchiveExportDialog BoostInventoryDialog BoostReconnectPrompt BoostServicesDialog CertificateDialog ConnectionDialog WorkspaceExportDialog ArchiveExportSheet ExpertStartDialog FullProbeDialog LaunchModeDialog LibraryProtectionDialog PcbLocatorDialog ProgramNameDialog RemoveProfileDialog RouteOutcomeDialog WindowsExpertStartDialog WireChangeDialog SubscriptionReviewHost TraceSamplesDialog",
    "popup": "InstrumentMenuItem DropdownMenuItem AddBlockMenu ExpertWorkspaceMenu JournalCopyOptions",
    "editor": "DestinationRedirectEditor ExitTimingEditor DirectDnsEditor DnsServersEditor ConnectionNetworkEditor ExpertDnsEditor ExpertFolderEditor ExpertHealthEditor ExpertLifecycleEditor ExpertProfileLifecycleEditor ExpertRuleEditor ExpertTargetEditor HealthEndpointEditor ProfileExtensionsEditor ProxyCredentialsEditor RouteConditionBlockEditor RouteConditionsEditor RouteValueEditor SimulationNetworkEditor DnsGroupEditor ExtensionProperty ProxyCredentialsFields NetworkFields ImportForm PropertyDirectory DesktopProfileEditor RouteCountryEditor RoutePatternEditor SubscriptionOptions",
    "surface": "AppNavHost Window DialogWindow Tray DesktopNetworkWindow AndroidView SwingPanel composable DesktopRecoveryWindow ReportFileWindow",
    "action": "clickable combinedClickable toggleable selectable triStateToggleable CustomAccessibilityAction onPreviewKeyEvent draggable pointerInput onKeyEvent pcbContextMenu pcbOverviewNavigation routeEditorDrag pcbEdgeInput pcbOverviewControl TraceScrubber TapeTransport SiteDial PriorityArrows PriorityControls PcbPartControls PaneGrip",
    "structure": "Scaffold Surface InstrumentPlate InstrumentCard Panel PanelCard InstrumentHeading RecentHost",
    "key": "InstrumentKey InstrumentAuxKey InstrumentIconKey InstrumentCommand LightGuideKey InstrumentActions InstrumentAction CassetteMechanismButton ConnectionPowerButton TapeKey TraceKey TrafficSummaryKey SiteCheckKey TraceChartKey BranchOptionsKey CreateKey ExpertReviewKey HomeBoostKey LegacyJournalKey PathComparisonKey PolicyReviewKey QuickPathKey ReadingKey SiteMeasureKey TransportKey AllowLocationButton AllowPhoneButton ChildRuleButton GroupActionButton SubscriptionNoticeKey TraceSamplesKey LibraryRecoveryKey MapButton PcbEdgeBreakButton RouteDecisionButton ProfileActionBlock PcbPlacementKeys WorkspaceSectionKeys ClearRequestHistory ReportActionsMenu RouteSaveBar ImportSubmitBar BoostInventoryKey BoostTrafficKey MinuteSummary CertificateChangesButton ExitHistoryButton ExpertBottomMenu FlowTransferKey PcbLocatorKey RelatedRequestsKey RouteSaveKey RunningProxyKey SchemeBackKey ServiceKey TunControl",
    "drawing": "Canvas drawWithCache drawBehind",
}
KIND = {name: key for key, names in GROUPS.items() for name in names.split()}
CALL = re.compile(r"\b(" + "|".join(KIND) + r")\s*(?=[({])")
# Preserve offsets so matches refer to exact source lines.
NON_CODE = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', re.S)
DECL = re.compile(r'\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(')
ENUM = re.compile(r'enum class (SettingPanel|ProfileProperty|Tab|ExpertPage|ExpertSection|ObservationPage)\b[^{]*\{([^}]+)')
ROUTE = re.compile(r'\bdata object (\w+) : Dest\("([^"]+)"\)')
TAG = re.compile(r'\btestTag\("([^"$]*)"\)')
SOURCES = ("src/main/java", "src/main/kotlin", "src/debug/java", "src/debug/kotlin")
FIELD = {"input", "number", "selector", "toggle", "dialog", "popup", "editor"}
TEST_LITERAL = re.compile(r'\b(?:onNodeWithTag|onAllNodesWithTag|hasTestTag|tag|invokeTag|clickTag|tapTag|findTag)\s*\(\s*(?:\w+,\s*)?"([\w.:-]+)"')
ARGUMENT = re.compile(r'\b(?:label|hint|title|placeholder|contentDescription)\s*=\s*(?:\{\s*)?(?:Text\()?(?:stringResource\()?\s*("[^"\n]*"|[\w.]+)')


def scope_end(code, start, opening, closing):
    depth = 1
    for pos in range(start + 1, len(code)):
        if code[pos] == opening:
            depth += 1
        elif code[pos] == closing:
            depth -= 1
            if not depth:
                return pos + 1
    return start


COMPOSABLE = re.compile(
    r'@(?:androidx\.compose\.runtime\.)?Composable\s+'
    r'(?:(?:private|internal|public|protected|actual|override|inline|operator|open|tailrec|infix|final)\s+'
    r'|@[\w.]+(?:\([^()]*\))?\s+)*$'
)


def declaration_end(code, declaration):
    # Ignore braces in default parameter bodies. Restrict a local helper to
    # its own block even when the remainder of the screen follows the helper.
    after = scope_end(code, declaration.end() - 1, "(", ")")
    suffix = re.match(r'\s*(?::\s*[^;={}]+)?\s*([={])', code[after:])
    if suffix is None:
        return after
    pos = after + suffix.end() - 1
    if code[pos] == "{":
        return scope_end(code, pos, "{", "}")
    # Expression-bodied function. Follow nested invocations and trailing lambdas.
    pos += 1
    while pos < len(code):
        char = code[pos]
        if char in "({[":
            end = scope_end(code, pos, char, {"(": ")", "{": "}", "[": "]"}[char])
            if end > pos:
                pos = end
                continue
        if char in "};" or char == "\n" and not re.match(r'\s*(?:\.|\?:)', code[pos + 1:]):
            return pos
        pos += 1
    return pos


def test_references(raw, name, references):
    code = NON_CODE.sub(lambda m: " " * len(m.group()), raw)
    for test in re.finditer(r'@(?:org.junit.)?Test\b[^(;{}]*?(?:\([^)]*\)\s*)?\s*fun\s+([\w]+|[\x60][^\x60]+[\x60])\s*\(\s*\)\s*\{', code):
        body = raw[test.end():scope_end(code, test.end() - 1, "{", "}")]
        for ref in TEST_LITERAL.finditer(body):
            references[ref[1]].add(f"{name}.{test[1].strip(chr(96))}")


def field_info(raw, code, call, references):
    start = call.end()
    region = raw[start:scope_end(code, start, "(", ")")] if code[start] == "(" else ""
    labels = [m[1].strip('"') for m in ARGUMENT.finditer(region)]
    tags = sorted(set(TAG.findall(region)))
    tests = sorted({name for tag in tags for name in references[tag]})
    # This is a source locator. Neither an untagged widget nor a helper call establishes coverage.
    return " / ".join(dict.fromkeys(labels))[:175], " ".join(tags), " | ".join(tests)


def files(module, bases):
    for base in bases:
        yield from sorted((ROOT / module / base).rglob("*.kt"))


def area(module, f):
    if module == "app" and "ui" in f.parts:
        return f.parts[f.parts.index("ui") + 1]
    if module == "core-ui":
        return f.stem
    if f.parent.name in ("expert", "observation", "protection"):
        return f.parent.name
    return f.stem


def index():
    rows, routes, fields = [], [], []
    references = defaultdict(set)
    tags = set()
    for module in MODULES:
        for f in files(module, ("src/test/java", "src/test/kotlin", "src/androidTest/java", "src/androidTest/kotlin")):
            raw = f.read_text(encoding="utf-8-sig")
            tags.update(re.findall(r'"([a-z]\w+)"', raw))
            test_references(raw, f.stem, references)
    for module, default_platform in MODULES.items():
        for f in files(module, SOURCES):
            # Only the Java-root controls are compiled on both platforms. Bitmap resources
            # in core-ui's Kotlin root use the Android renderer in the same Kotlin package.
            shared_controls = ROOT / "core-ui/src/main/java/app/lernet/ui/controls"
            platform = "Android" if module == "core-ui" and not f.is_relative_to(shared_controls) else default_platform
            raw = f.read_text(encoding="utf-8-sig")
            code = NON_CODE.sub(lambda m: " " * len(m.group()), raw)
            path = str(f.relative_to(ROOT).as_posix())
            breaks = [m.start() for m in re.finditer("\n", raw)]
            def line(offset):
                return bisect.bisect_left(breaks, offset) + 1
            for m in ROUTE.finditer(raw):
                routes.append((platform, "Dest", m[1], m[2], path, line(m.start())))
            for m in ENUM.finditer(raw):
                for v in re.finditer(r'\b([A-Z][A-Z_0-9]+)\s*\(\s*"?([^",)\n]+)', m[2]):
                    routes.append((platform, m[1], v[1], v[2].strip(), path, line(m.start(2) + v.start())))
            if not re.search(r'@Composable|setContent\s*[{(]|setContentView\s*\(|@androidx.compose.runtime.Composable|\b(?:DialogWindow|Window|Tray)\s*\(', code):
                continue
            declarations = list(DECL.finditer(code))
            starts = [m.start(1) for m in declarations]
            ends = [declaration_end(code, m) for m in declarations]
            def record(pos, kind, what, check=""):
                owner = bisect.bisect_right(starts, pos) - 1
                while owner >= 0 and pos >= ends[owner]:
                    owner -= 1
                name = declarations[owner][1] if owner >= 0 else ""
                rows.append((platform, area(module, f), kind, what, name, path, line(pos), check))
            for m in declarations:
                if COMPOSABLE.search(code[max(m.start()-500,0):m.start()]):
                    record(m.start(1), "function", m[1])
                    if re.search(r'(Sheet|Dialog|Window|Picker)$', m[1]):
                        record(m.start(1), "overlay", m[1])
            for m in CALL.finditer(code):
                if m.start() not in starts:
                    record(m.start(), KIND[m[1]], m[1])
                    if KIND[m[1]] in FIELD:
                        fields.append(rows[-1][:-1] + field_info(raw, code, m, references))
            for m in TAG.finditer(raw):
                if code[m.start():m.start()+7] == "testTag":
                    record(m.start(), "tag", m[1], "literal-in-test" if m[1] in tags else "")
    return sorted(rows, key=lambda x: (x[5], x[6])), routes, fields


# New composite fields should not disappear from review just because their name changed.
# Report source declarations separately until the component has a confirmed role.
CONTROL_ENDING = re.compile(
    r"(?:Dialog|Sheet|Popup|Prompt|Confirm|Overlay|Modal|Chooser|Popover|Picker|Menu|Choice|Selector|Tabs|Switch|Chips|Options"
    r"|Filter|Fields?|Input|Search|Editor|Drum|Spin|Form|Number|Host|Property|Address|Key|Button|Toggle|Radio|Check|Shortcut)$"
)


def candidates(records):
    for platform, area, kind, name, _, path, line, _ in records:
        if kind != "function" or name in KIND or not name[:1].isupper():
            continue
        if CONTROL_ENDING.search(name):
            yield platform, area, name, path, line


def tables():
    records, routes, fields = index()
    pending = list(candidates(records))
    return [
        ("controls.csv", "platform area kind control nearby_function path line indirect_reference", records),
        ("navigation.csv", "platform group page value path line", routes),
        ("candidates.csv", "platform area declaration path line", pending),
        ("fields.csv", "platform area kind control nearby_function path line label_or_resource tag_in_arguments literal_in_test", fields),
    ]


def export(root):
    root.mkdir(exist_ok=True, parents=True)
    data = tables()
    for filename, header, values in data:
        with (root / filename).open("w", encoding="utf-8-sig", newline="") as stream:
            writer = csv.writer(stream, delimiter=";")
            writer.writerow(header.split())
            writer.writerows(values)
    return {name: values for name, _, values in data}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "artifacts/LerNET-Studio/audit")
    args = parser.parse_args()
    data = export(args.out)
    records, routes = data["controls.csv"], data["navigation.csv"]
    fields, pending = data["fields.csv"], data["candidates.csv"]
    summary = {"files": len({r[5] for r in records}), "locations": Counter(r[2] for r in records), "controls_to_review": len(fields),
               "navigation": Counter(r[1] for r in routes), "possible_new_controls": len(pending)}
    print(json.dumps(summary, indent=2))
    if len({r[2] for r in routes if r[1] == "SettingPanel"}) != 10 or not records:
        raise SystemExit("Unexpected inventory. Check the declarations and update the index.")


if __name__ == "__main__":
    main()
