package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CustomApiClientTest {
    @Test fun imageDiscoveryRetainsFullCatalogForManualChoice() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"chat"},{"id":"gpt-image-1"},{"id":"custom-renderer"},{"id":"gpt-image-1"}]}"""))
            val result = CustomApiClient().discoverModels(server.url("/v1/images/generations").toString(), "key", MediaModelFilter.image)
                as ModelFetchResult.Success
            assertEquals(listOf("gpt-image-1"), result.models)
            assertEquals(listOf("chat", "custom-renderer", "gpt-image-1"), result.allModels)
            val request = server.takeRequest()
            assertEquals("/v1/models", request.path)
            assertEquals("Bearer key", request.getHeader("Authorization"))
        }
    }

    @Test fun authenticationErrorsAreNotPresentedAsAnEmptyCatalog() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad key"}"""))
            assertEquals(ModelFetchResult.Failure(401), CustomApiClient().discoverModels(server.url("/v1").toString(), "bad"))
        }
    }

    @Test fun malformedAndUnrelatedResponsesAreRejected() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            for (body in listOf("<html>proxy error</html>", """{"error":"denied"}""", "null")) {
                server.enqueue(MockResponse().setBody(body))
                assertEquals(ModelFetchResult.Failure(invalidResponse = true),
                    CustomApiClient().discoverModels(server.url("/v1").toString(), "key"))
            }
        }
    }

    @Test fun emptyAndNoMatchingModelsRemainSuccessfulResults() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"data":[]}"""))
            assertEquals(ModelFetchResult.Success(emptyList()),
                CustomApiClient().discoverModels(server.url("/v1").toString(), "key"))
            server.enqueue(MockResponse().setBody("""["custom-a","custom-b"]"""))
            val result = CustomApiClient().discoverModels(server.url("/v1").toString(), "key", MediaModelFilter.music)
                as ModelFetchResult.Success
            assertTrue(result.models.isEmpty())
            assertEquals(listOf("custom-a", "custom-b"), result.allModels)
        }
    }
}
