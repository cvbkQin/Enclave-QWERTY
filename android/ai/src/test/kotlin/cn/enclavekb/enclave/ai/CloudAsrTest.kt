package cn.enclavekb.enclave.ai

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CloudAsrTest {
    private val server = TestServer()

    @After fun tearDown() = server.close()

    private val samples = FloatArray(1600) { if (it % 2 == 0) 0.5f else -0.5f }

    @Test fun wavHeader() {
        val wav = Wav.encode(samples, 16_000)
        assertEquals(44 + 3200, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(16_000, (wav[24].toInt() and 0xFF) or ((wav[25].toInt() and 0xFF) shl 8))
    }

    @Test fun bailianFlash() = runBlocking {
        server.enqueue(json("""{"choices":[{"message":{"role":"assistant","content":"明天下午三点开会。","annotations":[{"type":"audio_info","language":"zh"}]}}]}"""))
        val config = CloudVoiceConfig(CloudVoiceProvider.BAILIAN_FLASH, "", "")
        val text = CloudAsr.transcribe(config, "sk-voice", samples, 16_000, server.http)
        assertEquals("明天下午三点开会。", text)
        val request = server.take()
        assertEquals("/compatible-mode/v1/chat/completions", request.url.encodedPath)
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"model\":\"qwen-audio-3.1-asr-flash-message\""))
        assertTrue(body.contains("data:audio/wav;base64,UklGR"))
        assertTrue(body.contains("\"enable_itn\":true"))
    }

    @Test fun openAiTranscription() = runBlocking {
        server.enqueue(json("""{"text":" hello there "}"""))
        val config = CloudVoiceConfig(CloudVoiceProvider.OPENAI, "https://api.openai.com/v1/", "whisper-1")
        assertEquals("hello there", CloudAsr.transcribe(config, "sk", samples, 16_000, server.http))
        val request = server.take()
        assertEquals("/v1/audio/transcriptions", request.url.encodedPath)
        assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        assertTrue(request.body!!.utf8().contains("whisper-1"))
    }

    @Test fun errorsCarryCode() = runBlocking {
        server.enqueue(json("""{"error":"bad key"}""", 401))
        try {
            CloudAsr.transcribe(CloudVoiceConfig(CloudVoiceProvider.OPENAI, "", ""), "sk", samples, 16_000, server.http)
            fail()
        } catch (e: CloudAsrError) {
            assertEquals(401, e.code)
            assertEquals(LLMFailure.Unauthorized, e.failure)
        }
    }

    @Test fun realtimeEvents() {
        val updates = ArrayList<Pair<String, String>>()
        val asr = RealtimeAsr(CloudVoiceConfig(CloudVoiceProvider.BAILIAN_REALTIME, "", ""), "sk", onText = { t, p -> updates.add(t to p) })
        val run = asr.runTask().toString()
        assertTrue(run.contains("\"action\":\"run-task\"") && run.contains("\"model\":\"fun-asr-realtime\"") && run.contains("\"sample_rate\":16000"))
        asr.handle(null, """{"header":{"event":"task-started","task_id":"t"}}""")
        asr.handle(null, """{"header":{"event":"result-generated"},"payload":{"output":{"sentence":{"begin_time":0,"end_time":null,"text":"明天"}}}}""")
        asr.handle(null, """{"header":{"event":"result-generated"},"payload":{"output":{"sentence":{"begin_time":0,"end_time":1200,"text":"明天开会。","sentence_end":true}}}}""")
        asr.handle(null, """{"header":{"event":"result-generated"},"payload":{"output":{"sentence":{"begin_time":1300,"end_time":null,"text":"记得"}}}}""")
        assertEquals(listOf("" to "明天", "明天开会。" to "", "明天开会。" to "记得"), updates)
        assertEquals("明天开会。", asr.text)
    }
}
