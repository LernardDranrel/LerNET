import app.lernet.config.update.ReleaseUpdates;
import java.nio.file.*;
import java.util.*;

public class ReleaseFeedCheck {
    public static void main(String[] args) throws Exception {
        var reader = ReleaseUpdates.INSTANCE;
        var view = reader.parse(Files.readString(Path.of(args[0])).replaceFirst("^\\uFEFF",""));
        var version = args[1];
        if (!view.getVersion().equals(version) || !reader.isNewer(version, args[2]) || reader.isNewer(version,version))
            throw new IllegalStateException("Wrong version selection in release monitor");
        var expected = new HashSet<String>(List.of("LerNET-"+version+"-android.apk","LerNET-"+version+"-install.exe","LerNET-"+version+"-windows-portable.zip","SHA256SUMS-"+version+".txt"));
        for (var asset : view.getAssets()) {
            if (!expected.remove(asset.getName()) || asset.getSha256()==null) throw new IllegalStateException("Unexpected file or missing digest");
        }
        if (!expected.isEmpty() || view.windowsInstaller()==null || !view.windowsInstaller().getName().equals("LerNET-"+version+"-install.exe"))
            throw new IllegalStateException("Incomplete update feed");
        System.out.println("ReleaseUpdates accepted "+version+" over "+args[2]+" with four assets and no offer on "+version);
    }
}
