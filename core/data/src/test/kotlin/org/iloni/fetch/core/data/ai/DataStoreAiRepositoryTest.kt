package org.iloni.fetch.core.data.ai

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.DataModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class DataStoreAiRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var phoneKey = newKey()
    private val cipher = AesKeyCipher { phoneKey }
    private val file by lazy { folder.newFolder().resolve("ai.preferences_pb") }

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun TestScope.repository() =
        DataStoreAiRepository(DataModule.settingsStore(scope = backgroundScope) { file }, cipher)

    private suspend fun AiRepository.connection(provider: AiProvider) = settings.first().connections.getValue(provider)

    @Test
    fun nothingIsSetUpAtFirst() =
        runTest {
            val settings = repository().settings.first()

            assertNull(settings.provider)
            assertNull(settings.current)
            assertFalse(settings.connections.values.any { it.isReady || it.hasKey || it.isNoticeAccepted })
        }

    @Test
    fun aProviderNeedsAKeyAndAModel() =
        runTest {
            val repository = repository()
            repository.setProvider(AiProvider.Anthropic)
            repository.setModel(AiProvider.Anthropic, "a-model")
            assertFalse(
                "no key",
                repository.settings
                    .first()
                    .current!!
                    .isReady,
            )

            repository.setKey(AiProvider.Anthropic, "https://api.anthropic.com", KEY)

            val current = repository.settings.first().current!!
            assertTrue(current.isReady)
            assertEquals(AiProvider.Anthropic.address, current.address)
        }

    @Test
    fun aCompatibleServerNeedsNoKey() =
        runTest {
            val repository = repository()
            repository.setAddress("http://192.168.1.5:11434/v1")
            assertFalse("no model", repository.connection(AiProvider.Compatible).isReady)

            repository.setModel(AiProvider.Compatible, "llama")

            assertTrue(repository.connection(AiProvider.Compatible).isReady)
            assertNull(repository.access(AiProvider.Compatible).key)
        }

    @Test
    fun eachProviderKeepsItsSetup() =
        runTest {
            val repository = repository()
            repository.setProvider(AiProvider.Gemini)
            repository.setModel(AiProvider.Gemini, "g")
            repository.setKey(AiProvider.Gemini, AiProvider.Gemini.address!!, KEY)

            repository.setProvider(AiProvider.Anthropic)
            repository.setProvider(null)

            assertNull(repository.settings.first().current)
            val access = repository.access(AiProvider.Gemini)
            assertEquals(listOf("g", KEY), listOf(access.model, access.key))
            assertNull(repository.access(AiProvider.Anthropic).key)
        }

    @Test
    fun theKeyIsNowhereInTheFileOrInWords() =
        runTest {
            val repository = repository()
            repository.setKey(AiProvider.Anthropic, AiProvider.Anthropic.address!!, KEY)

            assertFalse(KEY in file.readBytes().toString(Charsets.ISO_8859_1))
            assertFalse(KEY in repository.access(AiProvider.Anthropic).toString())
            assertFalse(KEY in repository.settings.first().toString())
        }

    @Test
    fun anotherAddressStartsAnew() =
        runTest {
            val repository = repository()
            repository.setAddress("https://one.example/v1")
            repository.setKey(AiProvider.Compatible, "https://one.example/v1", KEY)
            repository.setModel(AiProvider.Compatible, "m")
            repository.acceptNotice(repository.connection(AiProvider.Compatible))
            assertTrue(repository.connection(AiProvider.Compatible).isNoticeAccepted)

            repository.setAddress("https://one.example/v1")
            assertTrue("the same address", repository.connection(AiProvider.Compatible).hasKey)

            repository.setAddress("https://two.example/v1")

            assertEquals(
                AiConnection(AiProvider.Compatible, "https://two.example/v1"),
                repository.connection(AiProvider.Compatible),
            )
            assertNull(repository.access(AiProvider.Compatible).key)
        }

    @Test
    fun aKeyOrANoticeForAnAddressThatChangedMeanwhileIsDropped() =
        runTest {
            val repository = repository()
            repository.setAddress("https://one.example/v1")
            val before = repository.connection(AiProvider.Compatible)
            repository.setAddress("https://two.example/v1")

            repository.setKey(AiProvider.Compatible, "https://one.example/v1", KEY)
            repository.acceptNotice(before)

            val now = repository.connection(AiProvider.Compatible)
            assertFalse(now.hasKey)
            assertFalse(now.isNoticeAccepted)
        }

    @Test
    fun aRemovedKeyIsGone() =
        runTest {
            val repository = repository()
            repository.setKey(AiProvider.Gemini, AiProvider.Gemini.address!!, KEY)
            repository.removeKey(AiProvider.Gemini)

            assertFalse(repository.connection(AiProvider.Gemini).hasKey)
            assertNull(repository.access(AiProvider.Gemini).key)
        }

    @Test
    fun aKeyThatCannotBeReadSaysSo() =
        runTest {
            val repository = repository()
            repository.setKey(AiProvider.Gemini, AiProvider.Gemini.address!!, KEY)
            phoneKey = newKey()

            try {
                repository.access(AiProvider.Gemini)
                fail("the key was read")
            } catch (error: AiKeyUnreadableException) {
                assertFalse(KEY in error.stackTraceToString())
            }
        }

    @Test
    fun whatIsEncryptedIsForOnePurposeAndNeverTheSameTwice() {
        val encrypted = cipher.encrypt(KEY, "one")

        assertEquals(KEY, cipher.decrypt(encrypted, "one"))
        assertNotEquals(encrypted, cipher.encrypt(KEY, "one"))
        assertThrows(GeneralSecurityException::class.java) { cipher.decrypt(encrypted, "two") }
        for (damaged in listOf("", "not base64!", "AAAA", encrypted.dropLast(8))) {
            assertThrows(GeneralSecurityException::class.java) { cipher.decrypt(damaged, "one") }
        }
    }

    private companion object {
        const val KEY = "test-key-0123456789"
    }
}
