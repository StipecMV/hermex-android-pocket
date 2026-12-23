package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallFunction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Screen card's tool match (#566 S3/S7, iOS `BotScreenUse.toolName`). */
class BotScreenUseTest {
    @Test
    fun onlyTheComputerUseToolOffersTheScreenCard() {
        assertTrue(BotScreenUse.isComputerUse(ToolCall(name = "computer_use")))
        assertTrue(
            BotScreenUse.isComputerUse(
                ToolCall(function = ToolCallFunction(name = " computer_use ")),
            ),
        )
        assertFalse(BotScreenUse.isComputerUse(ToolCall(name = "read_file")))
        assertFalse(BotScreenUse.isComputerUse(ToolCall(preview = "computer_use preview")))
        assertFalse(BotScreenUse.isComputerUse(ToolCall()))
    }
}
