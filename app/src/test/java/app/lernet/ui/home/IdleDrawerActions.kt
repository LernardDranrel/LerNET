package app.lernet.ui.home

/** The read-only fixture ignores commands. Each interaction test names the commands it observes. */
internal val idleDrawerActions = DrawerActions(
    files = DrawerFiles(
        onImport = {},
        onImportIntoGroup = {},
        onImportArchive = {},
        onExportAll = {},
        onExportGroup = {},
    ),
    profiles = DrawerProfiles(
        onSelect = {},
        onConfig = {},
        onRoutes = {},
        onDelete = {},
        onDuplicate = {},
        onRename = { _, _ -> },
        onMoveProfile = { _, _, _ -> },
        onReorderUngrouped = { _, _ -> },
    ),
    folders = DrawerFolders(
        onCreateGroup = {},
        onGroupRoutes = {},
        onRenameGroup = { _, _ -> },
        onDeleteGroup = {},
        onSetAutoFailover = { _, _ -> },
        onMoveGroup = { _, _ -> },
    ),
    onProbe = {},
)
