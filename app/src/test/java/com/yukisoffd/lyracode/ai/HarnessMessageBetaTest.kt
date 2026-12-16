package com.yukisoffd.lyracode.ai

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class HarnessMessageBetaTest {
    @Test fun onlyActualExtensionBlocksOptIn() {
        fun beta(parts: String) = harnessMessageBeta(JSONArray("""[{"role":"user","content":[$parts]}]"""))
        val image = """{"type":"image","source":{"type":"file","file_id":"file-api-x"}}"""
        assertNull(beta("""{"type":"tool_result","content":"tool_addition file_id"}"""))
        assertNull(beta("""{"type":"image","source":{"type":"base64","data":"ABCD"}}"""))
        assertEquals("files-api-2025-04-14", beta(image))
        assertEquals("mid-conversation-tool-changes-2026-07-01", beta("""{"type":"tool_removal"}"""))
        assertEquals("files-api-2025-04-14,mid-conversation-tool-changes-2026-07-01",
            beta("""{"type":"tool_result","content":[$image]},$image,{"type":"tool_addition"}"""))
    }
}
