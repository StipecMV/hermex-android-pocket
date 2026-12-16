package com.uzairansar.hermex.ui.chat

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView

/**
 * The Android side of iOS `ResponseSelectionInput`'s Ask Hermex edit action
 * (`HermesMobile/Features/Chat/ResponseSelectionInput.swift:252-285`, v2.2.0, issue #337).
 *
 * The pure half extracts the exact selected passage (whitespace included, like iOS
 * `text(in:)`); the callback attaches the action to a selectable response `TextView`'s text
 * selection menu, and is omitted where there is no composer to quote into.
 */
object ResponseSelectionAction {
    private const val ASK_HERMEX_MENU_ITEM_ID = 0x3370

    fun selectedPassage(text: CharSequence?, selectionStart: Int, selectionEnd: Int): String? {
        if (text == null) return null
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        if (start < 0 || end > text.length || start >= end) return null
        return text.subSequence(start, end).toString()
    }

    fun offersAskHermex(hasComposer: Boolean, hasSelection: Boolean): Boolean =
        hasComposer && hasSelection

    internal fun menuItemId(): Int = ASK_HERMEX_MENU_ITEM_ID
}

internal class AskHermexSelectionActionModeCallback(
    private val textView: TextView,
    private val title: String,
    var onAskHermex: ((String) -> Unit)?,
) : ActionMode.Callback {
    override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean = true

    override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
        menu ?: return true
        menu.removeItem(ResponseSelectionAction.menuItemId())
        val passage = selectedPassage() ?: return true
        if (!ResponseSelectionAction.offersAskHermex(onAskHermex != null, passage.isNotEmpty())) {
            return true
        }
        menu.add(Menu.NONE, ResponseSelectionAction.menuItemId(), Menu.NONE, title)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        return true
    }

    override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
        if (item?.itemId != ResponseSelectionAction.menuItemId()) return false
        val passage = selectedPassage() ?: return true
        val callback = onAskHermex ?: return true
        mode?.finish()
        callback(passage)
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode?) = Unit

    private fun selectedPassage(): String? =
        ResponseSelectionAction.selectedPassage(
            text = textView.text,
            selectionStart = textView.selectionStart,
            selectionEnd = textView.selectionEnd,
        )
}
