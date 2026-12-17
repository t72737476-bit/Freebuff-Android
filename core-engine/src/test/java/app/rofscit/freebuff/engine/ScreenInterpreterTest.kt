package app.rofscit.freebuff.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenInterpreterTest {

    private val esc = "\u001B"

    /** Frame awal meniru screenshot device. */
    private fun homeFrame(): List<String> = listOf(
        "███████╗██████╗ ███████╗███████╗",
        "██╔════╝██╔══██╗██╔════╝██╔════╝",
        "█████╗  ██████╔╝█████╗  █████╗  ",
        "DeepSeek V4.1 Flash 10/17 • High · /sdcard/Projects · " +
            "/ model to change · Chat: New chat · ? for help",
        "Fast • High · /sdcard/Projects · 5:00/5:00 hours remaining",
        "1 day streak 🎁 Every streak day earns XP toward rewards",
        "May use data for AI training",
        "Try one of these:",
        "Explain this codebase",
        "Find opportunities to refactor",
        "Improve my test coverage",
        "╭────────────────────────────────────────╮",
        "│ Enter a coding task                    │",
        "╰────────────────────────────────────────╯",
    )

    private fun eventsText(events: List<ChatEvent>): String =
        events.joinToString("\n") { event ->
            when (event) {
                is ChatEvent.UserMessage -> event.text
                is ChatEvent.AssistantText -> event.text
                is ChatEvent.ThinkLog -> event.title + " " + event.body
                is ChatEvent.ToolLog -> event.name + " " + event.detail
                is ChatEvent.ReviewBlock -> event.title + " " + event.code
                is ChatEvent.AdLine -> event.text
                is ChatEvent.SystemLine -> event.text
            }
        }

    private fun assertNoNoise(events: List<ChatEvent>) {
        val text = eventsText(events)
        for (noise in listOf(
            "█", "│", "╭", "Enter a coding task", "Add to the current task",
            "[>0q", "38;2", "Session active", "End session",
            "May use data for AI training", "hours remaining",
            "Starting your model session", "Esc: back to draft",
            "/ model to change", "Try one of these",
        )) {
            assertFalse("noise bocor: $noise dalam:\n$text", text.contains(noise))
        }
        assertFalse(text.contains(esc))
    }

    @Test
    fun homeFrameExtractsStateAndProducesNoTranscriptNoise() {
        val interpreter = ScreenInterpreter()
        var result = interpreter.onSnapshot(homeFrame(), emptyList())
        // Redraw frame yang sama berkali-kali tidak menggandakan apa pun.
        repeat(3) { result = interpreter.onSnapshot(homeFrame(), emptyList()) }

        assertEquals("DeepSeek V4.1 Flash · High", result.state.model)
        assertEquals("/sdcard/Projects", result.state.path)
        assertNotNull(result.state.adLine)
        assertTrue(result.state.adLine!!.contains("Every streak day earns XP"))
        // Info sesi hanya sisa jam + streak; mode ada di chip model.
        assertEquals(
            "5:00/5:00 jam tersisa · streak 1 hari",
            result.state.sessionInfo,
        )
        assertEquals(
            listOf(
                "Explain this codebase",
                "Find opportunities to refactor",
                "Improve my test coverage",
            ),
            result.state.suggestions,
        )
        assertFalse(result.state.busy)
        assertNoNoise(result.events)
        // Saran bukan transcript.
        assertFalse(eventsText(result.events).contains("Explain this codebase"))
    }

    @Test
    fun ansiFrameThroughVtScreenStaysClean() {
        val screen = VtScreen(110, 42)
        val frame = buildString {
            append("$esc[>0q$esc[>4;1m$esc[?25l")
            for (line in homeFrame()) {
                append("$esc[38;2;172;179;191m").append(line).append("$esc[0m\r\n")
            }
        }
        screen.feed(frame)
        // Redraw penuh tiga kali seperti TUI.
        repeat(3) {
            screen.feed("$esc[H$esc[2J")
            screen.feed(frame)
        }
        val interpreter = ScreenInterpreter()
        val result = interpreter.onSnapshot(screen.snapshotLines(), emptyList())
        assertEquals("DeepSeek V4.1 Flash · High", result.state.model)
        assertEquals("/sdcard/Projects", result.state.path)
        assertEquals(3, result.state.suggestions.size)
        assertNoNoise(result.events)
    }

    @Test
    fun thinkingVariantsCollapseToOneThinkLog() {
        val interpreter = ScreenInterpreter()
        interpreter.onSnapshot(homeFrame(), emptyList())
        val variants = listOf(
            "thinking... ■ Esc",
            "hinking... ■ Esc",
            "tinking... ■ Esc",
            "thnking... ■ Esc",
            "thiking... ■ Esc",
            "thinking... ■ Esc",
        )
        var result: ScreenInterpreter.Interpreted? = null
        for (variant in variants) {
            val lines = homeFrame().dropLast(3) + listOf(
                "Starting your model session... Your message is saved. " +
                    "Esc: back to draft",
                "Session active",
                "[09:50 AM] hai 1h 1m left",
                "✕ End session",
                variant,
                "Greeting and waiting for the first task.",
                "╭────────────────────────────────────────╮",
                "│ Add to the current task                │",
                "╰────────────────────────────────────────╯",
            )
            result = interpreter.onSnapshot(lines, listOf("hai"))
            val thinkLogs = result.events.filterIsInstance<ChatEvent.ThinkLog>()
            assertEquals("satu ThinkLog untuk $variant", 1, thinkLogs.size)
            assertTrue(thinkLogs[0].body.contains("Greeting and waiting"))
            assertTrue(result.state.busy)
            assertNoNoise(result.events)
            // Echo user tidak jadi bubble asisten.
            assertFalse(
                result.events.filterIsInstance<ChatEvent.AssistantText>()
                    .any { it.text.trim() == "hai" },
            )
        }
        assertNotNull(result)
    }

    @Test
    fun streamingAssistantTextDoesNotDuplicate() {
        val interpreter = ScreenInterpreter()
        val sent = listOf("hai")
        fun frame(answer: String, busy: Boolean): List<String> =
            listOf(
                "[09:50 AM] hai 1h 1m left",
                answer,
            ) + if (busy) {
                listOf("thinking... ■ Esc", "│ Add to the current task │")
            } else {
                listOf("│ Enter a coding task │")
            }

        var result = interpreter.onSnapshot(frame("Halo, saya bisa", true), sent)
        assertEquals(
            1,
            result.events.filterIsInstance<ChatEvent.AssistantText>().size,
        )
        result = interpreter.onSnapshot(
            frame("Halo, saya bisa membantu.", true),
            sent,
        )
        var assistants = result.events.filterIsInstance<ChatEvent.AssistantText>()
        assertEquals(1, assistants.size)
        assertEquals("Halo, saya bisa membantu.", assistants[0].text)

        // Selesai: snapshot sama berulang tidak menggandakan.
        repeat(3) {
            result = interpreter.onSnapshot(
                frame("Halo, saya bisa membantu.", false),
                sent,
            )
        }
        assistants = result.events.filterIsInstance<ChatEvent.AssistantText>()
        assertEquals(1, assistants.size)
        assertEquals("Halo, saya bisa membantu.", assistants[0].text)
        assertFalse(result.state.busy)
        assertNoNoise(result.events)
    }

    @Test
    fun thinkBodyCommittedOnceAfterBusyEnds() {
        val interpreter = ScreenInterpreter()
        val busyLines = listOf(
            "thinking... ■ Esc",
            "Greeting and waiting for the first task.",
            "│ Add to the current task │",
        )
        interpreter.onSnapshot(busyLines, listOf("hai"))
        val doneLines = listOf(
            "Greeting and waiting for the first task.",
            "Halo! Ada yang bisa saya bantu?",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(doneLines, listOf("hai"))
        repeat(2) { result = interpreter.onSnapshot(doneLines, listOf("hai")) }
        assertEquals(
            1,
            result.events.filterIsInstance<ChatEvent.ThinkLog>().size,
        )
        val assistants = result.events.filterIsInstance<ChatEvent.AssistantText>()
        assertEquals(1, assistants.size)
        assertEquals("Halo! Ada yang bisa saya bantu?", assistants[0].text)
    }

    @Test
    fun toolLogExitCodeAndReviewBlocks() {
        val interpreter = ScreenInterpreter()
        val lines = listOf(
            "Saya periksa dulu.",
            "Bash(npm test) exit code 0",
            "Glob(src/**/*.kt)",
            "```kotlin",
            "fun main() {",
            "    println(\"halo\")",
            "}",
            "```",
            "- baris lama",
            "+ baris baru",
            "- baris lain",
            "+ pengganti",
            "Completed in 12s",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(lines, emptyList())
        result = interpreter.onSnapshot(lines, emptyList())

        val tools = result.events.filterIsInstance<ChatEvent.ToolLog>()
        assertEquals(2, tools.size)
        assertEquals("Bash", tools[0].name)
        assertEquals("npm test", tools[0].detail)
        assertEquals(0, tools[0].exitCode)
        assertEquals("Glob", tools[1].name)

        val reviews = result.events.filterIsInstance<ChatEvent.ReviewBlock>()
        assertTrue(reviews.any { it.code.contains("fun main()") })
        assertTrue(reviews.any { it.code.contains("+ baris baru") })
        // "Completed in 12s" bukan baris transcript lagi.
        assertFalse(eventsText(result.events).contains("Completed in"))
        assertNoNoise(result.events)
    }

    @Test
    fun permissionPromptExtracted() {
        val interpreter = ScreenInterpreter()
        val lines = listOf(
            "Bash(rm -rf build)",
            "Do you want to proceed?",
            "❯ Yes",
            "  No",
        )
        val result = interpreter.onSnapshot(lines, emptyList())
        val permission = result.state.permission
        assertNotNull(permission)
        assertEquals("Do you want to proceed?", permission!!.title)
        assertEquals(listOf("Yes", "No"), permission.options)
        assertTrue(permission.detail.contains("rm -rf build"))
        assertFalse(result.state.busy)
        // Opsi tidak bocor jadi transcript.
        assertFalse(
            result.events.filterIsInstance<ChatEvent.AssistantText>()
                .any { it.text == "Yes" || it.text == "No" },
        )
    }

    @Test
    fun suggestionsOnOneLineSplitBySlash() {
        val interpreter = ScreenInterpreter()
        val result = interpreter.onSnapshot(
            listOf(
                "Try one of these: Explain this codebase / " +
                    "Find opportunities to refactor / Improve my test coverage",
                "│ Enter a coding task │",
            ),
            emptyList(),
        )
        assertEquals(
            listOf(
                "Explain this codebase",
                "Find opportunities to refactor",
                "Improve my test coverage",
            ),
            result.state.suggestions,
        )
        assertNoNoise(result.events)
    }

    @Test
    fun residualAnsiFragmentsInLinesAreCleaned() {
        val interpreter = ScreenInterpreter()
        val lines = listOf(
            "[>0q[>4;1m[38;2;172;179;191mJawaban bersih",
            "'n",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(lines, emptyList())
        result = interpreter.onSnapshot(lines, emptyList())
        val assistants = result.events.filterIsInstance<ChatEvent.AssistantText>()
        assertEquals(1, assistants.size)
        assertEquals("Jawaban bersih", assistants[0].text)
        assertNoNoise(result.events)
    }

    @Test
    fun resetClearsTranscriptAndState() {
        val interpreter = ScreenInterpreter()
        interpreter.onSnapshot(homeFrame(), emptyList())
        interpreter.reset()
        val result = interpreter.onSnapshot(
            listOf("Halo dunia", "│ Enter a coding task │"),
            emptyList(),
        )
        assertEquals(null, result.state.model)
        assertEquals(
            listOf("Halo dunia"),
            result.events.filterIsInstance<ChatEvent.AssistantText>()
                .map { it.text },
        )
    }

    @Test
    fun stateOnlyFromFrameNotScrollback() {
        // B1: prompt izin, spinner, dan saran lama di scrollback
        // tidak boleh mengunci dialog/busy/saran.
        val interpreter = ScreenInterpreter()
        val scrollback = listOf(
            "Bash(rm -rf build)",
            "Do you want to proceed?",
            "❯ Yes",
            "  No",
            "thinking... ■ Esc",
            "Greeting and waiting for the first task.",
            "Try one of these:",
            "Explain this codebase",
            "Find opportunities to refactor",
            "Improve my test coverage",
        )
        val frame = listOf(
            "Halo! Ada yang bisa saya bantu?",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(scrollback + frame, emptyList(), frame)
        result = interpreter.onSnapshot(scrollback + frame, emptyList(), frame)

        assertNull(result.state.permission)
        assertFalse(result.state.busy)
        assertTrue(result.state.suggestions.isEmpty())
        val text = eventsText(result.events)
        assertTrue(text.contains("Halo! Ada yang bisa saya bantu?"))
        assertFalse(text.contains("Do you want to proceed?"))
        assertFalse(text.contains("Explain this codebase"))
        // Ringkasan think lama tetap ThinkLog historis (bukan
        // bubble asisten, bukan hilang).
        assertTrue(
            result.events.filterIsInstance<ChatEvent.ThinkLog>()
                .any { it.body.contains("Greeting and waiting") },
        )
        assertFalse(
            result.events.filterIsInstance<ChatEvent.AssistantText>()
                .any { it.text.contains("Greeting and waiting") },
        )
    }

    @Test
    fun stateFromFrameTriggersBusyPermissionAndStickyModel() {
        // B1: state yang sama di frame aktif tetap memicu.
        val busyInterpreter = ScreenInterpreter()
        val busyFrame = listOf(
            "thinking... ■ Esc",
            "Greeting and waiting for the first task.",
            "│ Add to the current task │",
        )
        val busyResult = busyInterpreter.onSnapshot(
            listOf("Jawaban lama.") + busyFrame,
            emptyList(),
            busyFrame,
        )
        assertTrue(busyResult.state.busy)
        assertTrue(
            busyResult.events.filterIsInstance<ChatEvent.ThinkLog>()
                .any { it.body.contains("Greeting and waiting") },
        )

        val permissionInterpreter = ScreenInterpreter()
        val permissionFrame = listOf(
            "Bash(rm -rf build)",
            "Do you want to proceed?",
            "❯ Yes",
            "  No",
        )
        val permissionResult = permissionInterpreter.onSnapshot(
            listOf("Konteks lama.") + permissionFrame,
            emptyList(),
            permissionFrame,
        )
        assertNotNull(permissionResult.state.permission)
        assertEquals("Yes", permissionResult.state.permission!!.highlighted)
        assertFalse(permissionResult.state.busy)

        // Model/path lengket dari frame; status lain di scrollback
        // tidak menimpanya.
        val stickyInterpreter = ScreenInterpreter()
        val statusFrame = listOf(
            "DeepSeek V4.1 Flash 10/17 • High · /sdcard/Projects · " +
                "/ model to change · ? for help",
            "│ Enter a coding task │",
        )
        stickyInterpreter.onSnapshot(statusFrame, emptyList(), statusFrame)
        val plainFrame = listOf("Halo", "│ Enter a coding task │")
        val stickyResult = stickyInterpreter.onSnapshot(
            listOf(
                "ModelLain Pro 10/17 • Low · /sdcard/Lain · " +
                    "/ model to change · ? for help",
            ) + plainFrame,
            emptyList(),
            plainFrame,
        )
        assertEquals("DeepSeek V4.1 Flash · High", stickyResult.state.model)
        assertEquals("/sdcard/Projects", stickyResult.state.path)
    }

    @Test
    fun suppressedPermissionDoesNotReappearButDifferentDoes() {
        val interpreter = ScreenInterpreter()
        val frame = listOf(
            "Bash(rm -rf build)",
            "Do you want to proceed?",
            "❯ Yes",
            "  No",
        )
        assertNotNull(interpreter.onSnapshot(frame, emptyList()).state.permission)
        interpreter.suppressPermission()
        assertNull(interpreter.onSnapshot(frame, emptyList()).state.permission)

        val different = listOf(
            "Bash(ls -la)",
            "Do you want to proceed?",
            "❯ Yes",
            "  No",
        )
        assertNotNull(
            interpreter.onSnapshot(different, emptyList()).state.permission,
        )
    }

    @Test
    fun identicalLineInNextTurnAppearsAgain() {
        // M1: "Selesai." di turn 1 dan turn 2 sama-sama muncul.
        val interpreter = ScreenInterpreter()
        val turn1 = listOf("Selesai.", "│ Enter a coding task │")
        var result = interpreter.onSnapshot(turn1, listOf("kerjakan"))
        result = interpreter.onSnapshot(turn1, listOf("kerjakan"))
        assertEquals(
            listOf("Selesai."),
            result.events.filterIsInstance<ChatEvent.AssistantText>()
                .map { it.text },
        )

        interpreter.onUserTurn()
        val turn2 = listOf(
            "Selesai.",
            "",
            "Selesai.",
            "│ Enter a coding task │",
        )
        result = interpreter.onSnapshot(turn2, listOf("kerjakan lagi"))
        // Redraw turn 2 tidak menambah kemunculan ketiga.
        result = interpreter.onSnapshot(turn2, listOf("kerjakan lagi"))
        assertEquals(
            listOf("Selesai.", "Selesai."),
            result.events.filterIsInstance<ChatEvent.AssistantText>()
                .map { it.text },
        )
    }

    @Test
    fun authCodeIsRedactedFromTranscript() {
        // M3: URL login/auth_code tidak pernah masuk event.
        val interpreter = ScreenInterpreter()
        val lines = listOf(
            "Sesi berakhir, buka https://freebuff.com/login" +
                "?auth_code=RAHASIA123 untuk login lagi.",
            "auth_code=RAHASIA123",
            "Kode cadangan auth_code: RAHASIA123 jangan dibagikan.",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(lines, emptyList())
        result = interpreter.onSnapshot(lines, emptyList())
        assertTrue(
            result.events.filterIsInstance<ChatEvent.SystemLine>()
                .any { it.text == "Sesi berakhir — login ulang dari Home." },
        )
        val text = eventsText(result.events)
        assertFalse(text.contains("auth_code"))
        assertFalse(text.contains("RAHASIA123"))
        assertFalse(text.contains("freebuff.com/login"))

        // Juga di dalam fence kode.
        val fenceInterpreter = ScreenInterpreter()
        val fenceLines = listOf(
            "```",
            "val url = \"https://freebuff.com/login?auth_code=RAHASIA123\"",
            "val x = 1",
            "```",
            "Selesai.",
        )
        var fenceResult = fenceInterpreter.onSnapshot(fenceLines, emptyList())
        fenceResult = fenceInterpreter.onSnapshot(fenceLines, emptyList())
        val fenceText = eventsText(fenceResult.events)
        assertFalse(fenceText.contains("auth_code"))
        assertFalse(fenceText.contains("RAHASIA123"))
        assertTrue(fenceText.contains("val x = 1"))
    }

    @Test
    fun assistantProseAboutPermissionDoesNotTriggerDialog() {
        // M2: bahas izin tanpa penanda pilihan tidak memicu dialog.
        val prose = ScreenInterpreter()
        val proseResult = prose.onSnapshot(
            listOf(
                "Permission itu penting sebelum command berjalan.",
                "Yes berarti command diizinkan berjalan.",
                "Penjelasan lain yang cukup panjang di sini.",
                "│ Enter a coding task │",
            ),
            emptyList(),
        )
        assertNull(proseResult.state.permission)
        assertFalse(proseResult.state.busy)

        val continueProse = ScreenInterpreter()
        val continueResult = continueProse.onSnapshot(
            listOf(
                "Do you want to continue?",
                "Yes, nanti saja kita lanjutkan.",
                "No, berhenti dulu saja.",
                "│ Enter a coding task │",
            ),
            emptyList(),
        )
        assertNull(continueResult.state.permission)

        // Judul kata-kunci + >= 2 opsi tetap memicu, tanpa highlight.
        val keyword = ScreenInterpreter()
        val keywordResult = keyword.onSnapshot(
            listOf("Do you want to proceed?", "Yes", "No"),
            emptyList(),
        )
        assertNotNull(keywordResult.state.permission)
        assertNull(keywordResult.state.permission!!.highlighted)

        // Penanda ❯ memicu dan ter-parse sebagai highlighted.
        val marked = ScreenInterpreter()
        val markedResult = marked.onSnapshot(
            listOf("Run this command?", "  Yes", "❯ No"),
            emptyList(),
        )
        assertNotNull(markedResult.state.permission)
        assertEquals("No", markedResult.state.permission!!.highlighted)
    }

    @Test
    fun modelLabelInAssistantTextIsNotExtracted() {
        // M10: label bebas "Model: X" bukan sumber model resmi.
        val interpreter = ScreenInterpreter()
        val lines = listOf(
            "Model: GPT-9 Ultra",
            "Model: GPT-9 Ultra · High",
            "│ Enter a coding task │",
        )
        var result = interpreter.onSnapshot(lines, emptyList())
        result = interpreter.onSnapshot(lines, emptyList())
        assertNull(result.state.model)
    }

    /**
     * Fixture persis screenshot device v0.2.0: transcript hanya
     * boleh berisi ThinkLog greeting + bubble asisten (bubble user
     * "hai" dipegang FreebuffSession, echo-nya dibuang di sini).
     * Semua baris otomatis CLI — referral, timestamp, status
     * model, thinking/working, timer+Esc, footer — harus hilang,
     * chip model "DeepSeek V4.1 Flash · Efficient", dan path
     * config tidak boleh jadi path proyek.
     */
    @Test
    fun deviceScreenshotLinesProduceCleanTranscript() {
        val interpreter = ScreenInterpreter()
        val sent = listOf("hai")
        val statusLine = "DeepSeek V4.1 Flash Efficient · " +
            "~/.config/manicode · /model to change · Chat: hai"
        val header = listOf(
            "✦ Refer friends 'n earn hours:",
            "Copy invite link Learn More",
            "[10:57 AM]",
            "hai",
            statusLine,
            "Greeting and waiting for the user to describe their request.",
        )
        val sessionLine = "Fast · 5:00/5:00 hours remaining · 2 day streak"

        var result = interpreter.onSnapshot(
            header + listOf(
                "thinking...",
                "1s ■ Esc",
                "│ Add to the current task │",
                sessionLine,
                "↑↓ for history",
            ),
            sent,
        )
        assertTrue(result.state.busy)
        assertEquals("DeepSeek V4.1 Flash · Efficient", result.state.model)

        result = interpreter.onSnapshot(
            header + listOf(
                "thinking...",
                "2s ■ Esc",
                "working...",
                "│ Add to the current task │",
                sessionLine,
                "↑↓ for history",
            ),
            sent,
        )
        assertTrue(result.state.busy)

        val doneFrame = listOf(
            "✦ Refer friends 'n earn hours:",
            "Copy invite link Learn More",
            "[10:57 AM]",
            "hai",
            "DeepSeek V4.1 Flash Efficient · ~/.config/manicode · " +
                "/model to change · Chat: Hai",
            "Greeting and waiting for the user to describe their request.",
            "Halo! Ada yang bisa saya bantu?",
            "• 2s • △ ▽",
            "│ Enter a coding task │",
            sessionLine,
            "↑↓ for history",
        )
        result = interpreter.onSnapshot(doneFrame, sent)
        // Redraw frame selesai berkali-kali tidak menggandakan apa pun.
        repeat(3) { result = interpreter.onSnapshot(doneFrame, sent) }

        assertFalse(result.state.busy)
        // Hanya ThinkLog + bubble asisten; tidak ada event lain.
        assertEquals(2, result.events.size)
        val think = result.events.filterIsInstance<ChatEvent.ThinkLog>()
        assertEquals(1, think.size)
        assertEquals(
            "Greeting and waiting for the user to describe their request.",
            think[0].body,
        )
        assertEquals(2, think[0].durationSeconds)
        val assistants =
            result.events.filterIsInstance<ChatEvent.AssistantText>()
        assertEquals(1, assistants.size)
        assertEquals("Halo! Ada yang bisa saya bantu?", assistants[0].text)
        assertTrue(
            result.events.filterIsInstance<ChatEvent.UserMessage>().isEmpty(),
        )

        val text = eventsText(result.events)
        for (noise in listOf(
            "Refer friends", "earn hours", "Copy invite link",
            "Learn More", "[10:57 AM]", "10:57", "/model to change",
            "Chat: hai", "Chat: Hai", "manicode", "thinking",
            "working", "Esc", "△", "▽", "for history",
            "hours remaining", "day streak",
        )) {
            assertFalse("noise bocor: $noise dalam:\n$text", text.contains(noise))
        }
        // Echo user tidak jadi bubble asisten.
        assertFalse(assistants.any { it.text.trim().equals("hai", true) })

        // Chip model + sesi benar; path config ditolak (UI jatuh
        // ke proyek bawaan /sdcard/Projects).
        assertEquals("DeepSeek V4.1 Flash · Efficient", result.state.model)
        assertEquals(
            "5:00/5:00 jam tersisa · streak 2 hari",
            result.state.sessionInfo,
        )
        assertNull(result.state.path)
        assertFalse(result.state.modelPickerVisible)
        assertTrue(result.state.modelOptions.isEmpty())
    }

    @Test
    fun statusPathRejectsConfigAndUsesGuestProject() {
        val interpreter = ScreenInterpreter()
        var result = interpreter.onSnapshot(
            listOf(
                "DeepSeek V4.1 Flash Efficient · /root/.config/manicode · " +
                    "/model to change · Chat: hai",
                "│ Enter a coding task │",
            ),
            listOf("hai"),
        )
        assertNull(result.state.path)
        assertEquals("DeepSeek V4.1 Flash · Efficient", result.state.model)

        result = interpreter.onSnapshot(
            listOf(
                "DeepSeek V4.1 Flash Efficient · /sdcard/Projects · " +
                    "/model to change · Chat: hai",
                "│ Enter a coding task │",
            ),
            listOf("hai"),
        )
        assertEquals("/sdcard/Projects", result.state.path)

        // Path host storage dinormalisasi ke guest.
        val hostInterpreter = ScreenInterpreter()
        val hostResult = hostInterpreter.onSnapshot(
            listOf(
                "DeepSeek V4.1 Flash Efficient · " +
                    "/storage/emulated/0/Projects · /model to change",
                "│ Enter a coding task │",
            ),
            emptyList(),
        )
        assertEquals("/sdcard/Projects", hostResult.state.path)
    }

    @Test
    fun modelPickerDetectedFromFrameAndClearsWhenClosed() {
        val interpreter = ScreenInterpreter()
        val pickerFrame = listOf(
            "Select a model",
            "❯ DeepSeek V4.1 Flash · Efficient (current)",
            "  Model Alpha Pro · High",
            "  Model Beta Mini - Fast",
            "↑↓ to navigate · Enter to select · Esc to cancel",
        )
        var result = interpreter.onSnapshot(pickerFrame, listOf("/model"))
        assertTrue(result.state.modelPickerVisible)
        assertEquals(3, result.state.modelOptions.size)
        assertEquals("DeepSeek V4.1 Flash", result.state.modelOptions[0].name)
        assertTrue(result.state.modelOptions[0].selected)
        assertEquals("Efficient", result.state.modelOptions[0].detail)
        assertEquals("Model Alpha Pro", result.state.modelOptions[1].name)
        assertFalse(result.state.modelOptions[1].selected)
        assertEquals("High", result.state.modelOptions[1].detail)
        assertEquals("Model Beta Mini", result.state.modelOptions[2].name)
        assertEquals("Fast", result.state.modelOptions[2].detail)
        assertFalse(result.state.busy)
        // Baris picker tidak masuk transcript.
        val pickerText = eventsText(result.events)
        assertFalse(pickerText.contains("Select a model"))
        assertFalse(pickerText.contains("Model Alpha Pro"))

        // Picker tertutup: opsi hilang dari state.
        val chatFrame = listOf(
            "Halo! Ada yang bisa saya bantu?",
            "│ Enter a coding task │",
        )
        result = interpreter.onSnapshot(
            pickerFrame + chatFrame,
            listOf("/model"),
            chatFrame,
        )
        assertFalse(result.state.modelPickerVisible)
        assertTrue(result.state.modelOptions.isEmpty())
        // Sisa picker di scrollback tetap tidak masuk transcript.
        assertFalse(eventsText(result.events).contains("Model Alpha Pro"))
        assertTrue(
            eventsText(result.events)
                .contains("Halo! Ada yang bisa saya bantu?"),
        )
    }

    @Test
    fun modelPickerRadioMarkersAndNoFalsePositiveFromStatus() {
        val radio = ScreenInterpreter()
        val radioResult = radio.onSnapshot(
            listOf(
                "Choose model:",
                "● DeepSeek V4.1 Flash",
                "○ Model Alpha Pro",
                "○ Model Beta Mini",
            ),
            emptyList(),
        )
        assertTrue(radioResult.state.modelPickerVisible)
        assertEquals(3, radioResult.state.modelOptions.size)
        assertTrue(radioResult.state.modelOptions[0].selected)
        assertFalse(radioResult.state.modelOptions[1].selected)

        // Baris status "/model to change" bukan judul picker, dan
        // daftar bullet asisten sesudahnya bukan opsi model.
        val status = ScreenInterpreter()
        val statusResult = status.onSnapshot(
            listOf(
                "DeepSeek V4.1 Flash Efficient · /sdcard/Projects · " +
                    "/model to change · Chat: hai",
                "● Poin pertama penjelasan",
                "● Poin kedua penjelasan",
                "│ Enter a coding task │",
            ),
            listOf("hai"),
        )
        assertFalse(statusResult.state.modelPickerVisible)
        assertTrue(statusResult.state.modelOptions.isEmpty())
    }
}
