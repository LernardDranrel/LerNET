import app.lernet.config.transfer.*;
import app.lernet.routing.BoardShift;
import app.lernet.routing.ConditionCodec;
import app.lernet.routing.ConditionKind;
import app.lernet.routing.MatchJoin;
import app.lernet.desktop.DesktopLibrary;
import app.lernet.desktop.DesktopTransfer;
import app.lernet.desktop.StoredState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;

/**
 * Two ends of the offline Windows → Android → Windows exercise. Use only a fresh Studio test
 * library. No controller, process or networking. Run with the candidate's actual Windows jars.
 * 'out' writes a synthetic archive. Import on Android, export the library, then run 'back'.
 */
public final class StudioTransfer {
    private static final String SAMPLE = """
            {
              "format": "lernet-transfer",
              "version": 1,
              "scope": "all",
              "groups": [
                {
                  "id": "base",
                  "name": "Мастерская схем",
                  "profileIds": [
                    "main",
                    "spare"
                  ],
                  "autoSwap": true,
                  "connection": {
                    "countries": {
                      "main": "DE",
                      "spare": "NL"
                    }
                  },
                  "canvasLayout": "{\\"exit\\":{\\"x\\":35,\\"y\\":88},\\"pin:rule:program\\":{\\"x\\":77,\\"y\\":89,\\"shift\\":{\\"x\\":8,\\"y\\":-4}},\\"pipe:Работа\\":{\\"x\\":234,\\"y\\":567},\\"pin:pipe:Работа\\":{\\"x\\":234,\\"y\\":567,\\"shift\\":{\\"x\\":-8,\\"y\\":4}}}"
                }
              ],
              "profiles": [
                {
                  "id": "main",
                  "name": "Германия",
                  "source": "JSON_PASTE",
                  "selectedOutboundId": "omain",
                  "outbounds": [
                    {
                      "id": "omain",
                      "type": "socks",
                      "tag": "proxy",
                      "singBoxJson": "{\\"type\\":\\"socks\\",\\"tag\\":\\"proxy\\",\\"server\\":\\"127.0.0.1\\",\\"server_port\\":38005,\\"version\\":\\"5\\"}"
                    }
                  ],
                  "extensionsJson": "{\\"fixture\\":{\\"retain\\":true}}"
                },
                {
                  "id": "spare",
                  "name": "Нидерланды",
                  "source": "JSON_PASTE",
                  "selectedOutboundId": "ospare",
                  "outbounds": [
                    {
                      "id": "ospare",
                      "type": "socks",
                      "tag": "proxy",
                      "singBoxJson": "{\\"type\\":\\"socks\\",\\"tag\\":\\"proxy\\",\\"server\\":\\"127.0.0.1\\",\\"server_port\\":38006,\\"version\\":\\"5\\"}"
                    }
                  ]
                }
              ],
              "rules": [
                {
                  "id": "choice",
                  "ownerId": "grp_base",
                  "sortIndex": 0,
                  "action": "BLOCK",
                  "title": "Контрольное правило",
                  "join": "OR",
                  "domains": [
                    "example.invalid"
                  ],
                  "ipCidrs": [
                    "192.0.2.0/24"
                  ],
                  "position": {
                    "x": 115.5,
                    "y": 90
                  }
                },
                {
                  "id": "domain",
                  "ownerId": "grp_base",
                  "sortIndex": 1,
                  "title": "Портал",
                  "action": "PROXY",
                  "domainSuffixes": [
                    "work.example"
                  ]
                },
                {
                  "id": "program",
                  "ownerId": "grp_base",
                  "parentId": "domain",
                  "sortIndex": 0,
                  "title": "Точный путь",
                  "action": "PROXY",
                  "pipeName": "Работа",
                  "processes": [
                    "C:\\\\Program Files\\\\Test\\\\client.exe",
                    "!debug.exe"
                  ],
                  "blocksJson": "{\\"join\\":\\"AND\\",\\"blocks\\":[{\\"kind\\":\\"PROCESS\\",\\"values\\":[\\"C:\\\\\\\\Program Files\\\\\\\\Test\\\\\\\\client.exe\\",\\"!debug.exe\\"],\\"processFiles\\":true},{\\"kind\\":\\"NETWORK\\",\\"values\\":[\\"tcp\\"]}]}",
                  "position": {
                    "x": 115,
                    "y": 16
                  }
                },
                {
                  "id": "other",
                  "ownerId": "grp_base",
                  "parentId": "domain",
                  "sortIndex": 1,
                  "title": "Другие программы",
                  "action": "DIRECT"
                },
                {
                  "id": "regular",
                  "ownerId": "grp_base",
                  "sortIndex": 2,
                  "title": "Остальной трафик",
                  "action": "PROXY"
                },
                {
                  "id": "spare-rule",
                  "ownerId": "grp_base",
                  "parentId": "orphan",
                  "sortIndex": 0,
                  "title": "Отложенная ветка",
                  "action": "DIRECT",
                  "domains": [
                    "held.invalid"
                  ]
                },
                {
                  "id": "spare-default",
                  "ownerId": "grp_base",
                  "parentId": "spare-rule",
                  "sortIndex": 0,
                  "title": "Вложенное действие",
                  "action": "PROXY",
                  "pipeName": "Работа"
                }
              ],
              "selectedProfileId": "main",
              "selectedFolderId": "base"
            }
            """;

    private static void require(boolean good, String field) {
        if (!good) throw new IllegalStateException("Mismatch in " + field);
    }

    private static void check(TransferBundle bundle) {
        var group = bundle.getGroups().stream().filter(g -> g.getName().equals("Мастерская схем")).findFirst().orElseThrow();
        require(group.getAutoSwap(), "automatic switching");
        var members = group.getProfileIds().stream()
            .map(id -> bundle.getProfiles().stream().filter(p -> p.getId().equals(id)).findFirst().orElseThrow()).toList();
        require(members.stream().map(TransferProfile::getName).toList().equals(
            List.of("Германия", "Германия (копия)", "Нидерланды")), "priority");
        var codes = group.getConnection().getCountries();
        require(members.stream().map(p -> codes.get(p.getId())).toList().equals(List.of("DE", "DE", "NL")), "countries");
        var exits = members.stream().map(TransferProfile::getSelectedOutboundId).toList();
        require(exits.stream().distinct().count() == members.size(), "private outbound identities");
        for (int i = 0; i < members.size(); i++) {
            var profile = members.get(i);
            var active = profile.getOutbounds().stream().filter(out -> out.getId().equals(profile.getSelectedOutboundId())).findFirst().orElseThrow();
            require(active.getSingBoxJson().contains(i == 2 ? "38006" : "38005"), "active exit");
            if (i < 2) require(Objects.toString(profile.getExtensionsJson(), "").contains("retain"), "source properties");
        }
        var rule = bundle.getRules().stream().filter(r -> r.getOwnerId().equals("grp_" + group.getId())
            && r.getTitle().equals("Контрольное правило")).findFirst().orElseThrow();
        require(rule.getJoin().equals("OR") && rule.getAction().equalsIgnoreCase("BLOCK"), "OR decision");
        require(rule.getDomains().equals(List.of("example.invalid")) && rule.getIpCidrs().equals(List.of("192.0.2.0/24")), "conditions");
        require(new TransferPoint(115.5f, 90f).equals(rule.getPosition()), "rule position");
        require(Objects.toString(group.getCanvasLayout(), "").contains("exit"), "other canvas elements");
        var owner = "grp_" + group.getId();
        var rows = bundle.getRules().stream().filter(r -> owner.equals(r.getOwnerId())).toList();
        require(rows.size() == 7, "whole tree");
        var portal = rows.stream().filter(r -> "Портал".equals(r.getTitle())).findFirst().orElseThrow();
        var process = rows.stream().filter(r -> "Точный путь".equals(r.getTitle())).findFirst().orElseThrow();
        require(portal.getId().equals(process.getParentId()) && process.getPipeName().equals("Работа"), "nested channel");
        var conditions = ConditionCodec.INSTANCE.decodeStrict(process.getBlocksJson());
        require(conditions.getJoin() == MatchJoin.AND && conditions.getBlocks().size() == 2, "two blocks");
        var exact = conditions.getBlocks().get(0);
        require(exact.getKind() == ConditionKind.PROCESS && exact.getProcessFiles() &&
            exact.getValues().equals(List.of("C:\\Program Files\\Test\\client.exe", "!debug.exe")) &&
            exact.getValues().equals(process.getProcesses()), "one exact executable, one excluded process");
        require(conditions.getBlocks().get(1).getKind() == ConditionKind.NETWORK &&
            conditions.getBlocks().get(1).getValues().equals(List.of("tcp")), "structured network condition");
        var manual = new TransferPoint(77f, 89f, new BoardShift(8f, -4f));
        require(manual.equals(process.getPosition()), "pin wins over an older coordinate");
        require(manual.equals(TransferCodec.INSTANCE.pointInLayout(group.getCanvasLayout(), process.getId())), "remapped pin");
        var canvas = TransferBoard.INSTANCE.pointMap(group.getCanvasLayout());
        require(new BoardShift(-8f, 4f).equals(canvas.get("pin:pipe:Работа").getShift()), "relative channel mount");
        var suspended = rows.stream().filter(r -> "Отложенная ветка".equals(r.getTitle())).findFirst().orElseThrow();
        require("orphan".equals(suspended.getParentId()), "inactive subtree");
        require(rows.stream().anyMatch(r -> suspended.getId().equals(r.getParentId()) && r.getPipeName().equals("Работа")),
            "detached fallback");
        require(rows.stream().anyMatch(r -> portal.getId().equals(r.getParentId()) && r.getSortIndex() == 1 &&
            r.getAction().equalsIgnoreCase("direct")), "fallback outcome and priority");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("out|back <archive path>");
        var file = Path.of(args[1]);
        var transfer = DesktopTransfer.INSTANCE;
        if ("out".equals(args[0])) {
            var initial = transfer.merge(new StoredState(), SAMPLE);
            var copyId = java.util.UUID.randomUUID().toString();
            var copy = DesktopLibrary.INSTANCE.duplicate(initial, initial.getSelectedProfileId(), copyId);
            require(copy.getProfiles().stream().filter(p -> copyId.equals(p.getId())).count() == 1, "reviewed copy");
            var raw = transfer.export(copy, null);
            check(TransferCodec.INSTANCE.decode(raw));
            Files.writeString(file, raw, StandardOpenOption.CREATE_NEW);
            System.out.println("PASS windows-out: 3 members, 3 private exits, 7 rules, exact process, detached tree, pins, countries");
        } else if ("back".equals(args[0])) {
            var review = transfer.review(new StoredState(), Files.readString(file));
            var bundle = review.accepted(false, false);
            check(bundle);
            var next = transfer.materializeWorkspace(new StoredState(), bundle);
            check(TransferCodec.INSTANCE.decode(transfer.export(next, null)));
            var copied = transfer.merge(new StoredState(), TransferCodec.INSTANCE.encode(bundle));
            check(TransferCodec.INSTANCE.decode(transfer.export(copied, null)));
            System.out.println("PASS android-back: exact restoration and independent copy, identities, fields, order, OR, AND, exact process, channel, detached tree and relative pins");
        } else throw new IllegalArgumentException("out|back");
    }
}
