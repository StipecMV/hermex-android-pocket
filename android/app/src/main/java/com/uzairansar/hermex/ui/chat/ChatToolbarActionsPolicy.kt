package com.uzairansar.hermex.ui.chat

/**
 * iOS `ChatView.showsTrailingActions` (#1718): the trailing chat action cluster is drawn only
 * when at least one action inside it shows, so an empty cluster never draws a blank corner
 * button. The Android toolbar's Session actions menu is itself an action.
 */
internal object ChatToolbarActionsPolicy {
    fun showsTrailingCluster(
        showsFilesButton: Boolean,
        showsGitControls: Boolean,
        hasRepository: Boolean,
        showsSessionActions: Boolean,
        showsDelegatedWork: Boolean,
    ): Boolean = showsFilesButton ||
        (showsGitControls && hasRepository) ||
        showsSessionActions ||
        showsDelegatedWork
}
