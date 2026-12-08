import java.nio.file.Path;
import app.lernet.desktop.DesktopStore;

class WindowsProfileCheck {
    public static void main(String[] args) {
        var state = new DesktopStore(Path.of(args[0])).load();
        if (!"qa-work".equals(state.getSelectedProfileId()) || state.getProfiles().size() != 1
            || !"Upgrade sample".equals(state.getProfiles().get(0).getName())
            || !"work".equals(state.getProfiles().get(0).getGroupId())
            || state.getGroups().size() != 1 || !state.getGroups().get(0).getAutoSwap()) {
            throw new IllegalStateException("Profile or folder changed across installation");
        }
        System.out.println("Selected profile and folder verified using the installed classes.");
    }
}
