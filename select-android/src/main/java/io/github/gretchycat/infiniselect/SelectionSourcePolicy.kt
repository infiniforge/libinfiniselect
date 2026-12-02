package io.github.gretchycat.infiniselect

/** Installed-but-unavailable Folder is an error, never permission to bypass it. */
internal object SelectionSourcePolicy {
    enum class Route { FOLDER, SAF, UNAVAILABLE }
    fun choose(folderInstalled: Boolean, requireFolder: Boolean = false, folderStartFailed: Boolean = false): Route = when {
        folderInstalled -> if (folderStartFailed) Route.UNAVAILABLE else Route.FOLDER
        requireFolder -> Route.UNAVAILABLE
        else -> Route.SAF
    }
}
