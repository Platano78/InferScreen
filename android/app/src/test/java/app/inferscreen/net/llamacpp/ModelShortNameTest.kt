package app.inferscreen.net.llamacpp

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelShortNameTest {
    @Test fun `a file path id shows the file name, not a directory`() {
        assertEquals("STORIES260K", modelShortName("/srv/llm/some-long-directory/stories260K.gguf"))
        assertEquals("MODEL-Q4", modelShortName("C:\\models\\sub\\model-q4.gguf"))
    }
    @Test fun `a plain id is unchanged apart from case, suffix and length`() {
        assertEquals("TINY", modelShortName("tiny"))
        assertEquals("TINY", modelShortName("tiny.gguf"))
        assertEquals("MISTRAL:LATEST", modelShortName("mistral:latest"))
        assertEquals("A-VERY-LONG-MODEL-NAME-F", modelShortName("a-very-long-model-name-for-a-seat"))
    }
    @Test fun `a namespaced id shows the model part`() {
        assertEquals("MODEL-A:Q4", modelShortName("hf.co/someone/model-a:Q4"))
        assertEquals("MODEL-B", modelShortName("publisher/model-b"))
    }
    @Test fun `odd ids never come out empty`() {
        assertEquals("DIR", modelShortName("/srv/dir/"))
        assertEquals("/", modelShortName("/"))
        assertEquals("", modelShortName(""))
    }
}
