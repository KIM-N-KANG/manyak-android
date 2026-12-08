package app.manyak.update.data.repository

import app.manyak.network.data.di.DataLayerConfig
import app.manyak.update.data.RecommendationDismissal
import app.manyak.update.data.RecommendationDismissalStore
import app.manyak.update.data.api.AppVersionPolicyApi
import app.manyak.update.data.api.dto.AppVersionPolicyDto
import app.manyak.update.entity.AppUpdateRequirement
import app.manyak.update.entity.AppUpdateState
import app.manyak.update.entity.AppVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Response
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateRepositoryImplTest {
    @Test
    fun `최소 버전보다 낮으면 필수 업데이트와 스토어 링크를 낸다`() =
        runTest {
            val repository = repository(policy(minimum = "1.11.1", recommended = "1.12.0"))

            repository.refresh()

            assertEquals(AppUpdateState(AppUpdateRequirement.REQUIRED, STORE_URL), repository.state.value)
        }

    @Test
    fun `최소 버전 이상이고 권장 버전보다 낮으면 권장 안내다`() =
        runTest {
            val repository = repository(policy(minimum = "1.11.0", recommended = "1.11.1"))

            repository.refresh()

            assertEquals(AppUpdateRequirement.RECOMMENDED, repository.state.value.requirement)
        }

    @Test
    fun `두 값이 없거나 형식이 아니면 안내하지 않는다`() =
        runTest {
            val repository = repository(policy(minimum = null, recommended = "next"))

            repository.refresh()

            assertEquals(AppUpdateRequirement.NONE, repository.state.value.requirement)
        }

    @Test
    fun `조회가 실패하면 막지 않는다`() =
        runTest {
            listOf(
                FakeApi { throw IOException("offline") },
                FakeApi { Response.error(404, "{}".toResponseBody()) },
                FakeApi { Response.error(503, "{}".toResponseBody()) },
            ).forEach { api ->
                val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())

                repository.refresh()

                assertEquals(AppUpdateState(), repository.state.value)
            }
        }

    @Test
    fun `426을 받으면 정책 없이도 필수이고 다음 조회가 실패해도 풀지 않는다`() =
        runTest {
            val api = FakeApi { throw IOException("offline") }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())

            repository.onAppUpdateRequired()
            repository.refresh()

            assertEquals(AppUpdateRequirement.REQUIRED, repository.state.value.requirement)
            assertNull(repository.state.value.storeUrl)
        }

    @Test
    fun `426 뒤 조회가 성공하면 정책 판정을 따른다`() =
        runTest {
            val repository = repository(policy(minimum = null, recommended = null))

            repository.onAppUpdateRequired()
            repository.refresh()

            assertEquals(AppUpdateRequirement.NONE, repository.state.value.requirement)
        }

    @Test
    fun `권장 안내를 닫으면 바로 내리고 24시간 안의 다음 조회에서도 띄우지 않는다`() =
        runTest {
            val store = FakeDismissalStore()
            val repository = AppUpdateRepositoryImpl(FakeApi { policy(null, "1.12") }, store, config())
            repository.refresh()

            repository.dismissRecommendation()
            repository.refresh()

            assertEquals(AppUpdateRequirement.NONE, repository.state.value.requirement)
            assertEquals(AppVersion(1, 12, 0), store.dismissal?.version)
        }

    @Test
    fun `닫은 지 24시간이 지나면 다시 띄운다`() =
        runTest {
            val store = FakeDismissalStore(dismissedAt("1.12.0", System.currentTimeMillis() - DAY_MILLIS - 1))
            val repository = AppUpdateRepositoryImpl(FakeApi { policy(null, "1.12.0") }, store, config())

            repository.refresh()

            assertEquals(AppUpdateRequirement.RECOMMENDED, repository.state.value.requirement)
        }

    @Test
    fun `권장 버전이 바뀌면 24시간 안이어도 다시 띄운다`() =
        runTest {
            val store = FakeDismissalStore(dismissedAt("1.12.0", System.currentTimeMillis()))
            val repository = AppUpdateRepositoryImpl(FakeApi { policy(null, "1.13.0") }, store, config())

            repository.refresh()

            assertEquals(AppUpdateRequirement.RECOMMENDED, repository.state.value.requirement)
        }

    @Test
    fun `닫아 둔 동안에도 필수 업데이트는 띄운다`() =
        runTest {
            val store = FakeDismissalStore(dismissedAt("1.12.0", System.currentTimeMillis()))
            val repository = AppUpdateRepositoryImpl(FakeApi { policy("1.12.0", "1.12.0") }, store, config())

            repository.refresh()

            assertEquals(AppUpdateRequirement.REQUIRED, repository.state.value.requirement)
        }

    @Test
    fun `스토어 링크가 없으면 권장 안내를 띄우지 않고 필수 화면은 띄운다`() =
        runTest {
            val recommended =
                AppUpdateRepositoryImpl(
                    FakeApi { Response.success(AppVersionPolicyDto(null, "1.12.0", null)) },
                    FakeDismissalStore(),
                    config(),
                )
            val required =
                AppUpdateRepositoryImpl(
                    FakeApi { Response.success(AppVersionPolicyDto("1.12.0", null, null)) },
                    FakeDismissalStore(),
                    config(),
                )

            recommended.refresh()
            required.refresh()

            assertEquals(AppUpdateRequirement.NONE, recommended.state.value.requirement)
            assertEquals(AppUpdateState(AppUpdateRequirement.REQUIRED, null), required.state.value)
        }

    @Test
    fun `https 가 아니거나 호스트가 없는 스토어 링크는 쓰지 않는다`() =
        runTest {
            listOf(
                "intent://details#Intent;end",
                "http://play.google.com/store",
                "https:///details",
                "https://",
            ).forEach {
                val dto = AppVersionPolicyDto("1.12.0", null, it)
                val repository =
                    AppUpdateRepositoryImpl(FakeApi { Response.success(dto) }, FakeDismissalStore(), config())

                repository.refresh()

                assertNull(it, repository.state.value.storeUrl)
            }
        }

    @Test
    fun `앱 버전이 형식이 아니면 조회하지 않는다`() =
        runTest {
            var calls = 0
            val api =
                FakeApi {
                    calls++
                    policy("9.0.0", null)
                }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config(appVersion = "1.11.0-local"))

            repository.refresh()

            assertEquals(0, calls)
            assertEquals(AppUpdateState(), repository.state.value)
        }

    @Test
    fun `조회 중에 다시 부르면 진행 중인 조회 하나로 끝난다`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            var calls = 0
            val api =
                SuspendingApi {
                    calls++
                    gate.await()
                    policy(null, "1.12.0")
                }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())

            val first = launch { repository.refresh() }
            runCurrent()
            repository.refresh()
            gate.complete(Unit)
            first.join()

            assertEquals(1, calls)
            assertEquals(AppUpdateRequirement.RECOMMENDED, repository.state.value.requirement)
        }

    @Test
    fun `조회 중에 426을 받으면 먼저 보낸 응답은 버리고 한 번 더 읽는다`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val responses = ArrayDeque(listOf(policy(null, null), policy("1.12.0", null)))
            var calls = 0
            val api =
                SuspendingApi {
                    calls++
                    if (calls == 1) gate.await()
                    responses.removeFirst()
                }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())

            val reading = launch { repository.refresh() }
            runCurrent()
            repository.onAppUpdateRequired()
            gate.complete(Unit)
            reading.join()

            assertEquals(2, calls)
            assertEquals(AppUpdateState(AppUpdateRequirement.REQUIRED, STORE_URL), repository.state.value)
        }

    @Test
    fun `링크 없이 막혔으면 업데이트 버튼이 정책을 다시 읽어 받은 링크를 준다`() =
        runTest {
            var calls = 0
            val api =
                FakeApi {
                    calls++
                    policy("1.12.0", null)
                }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())
            repository.onAppUpdateRequired()

            assertEquals(STORE_URL, repository.storeUrlForUpdate())
            assertEquals(STORE_URL, repository.storeUrlForUpdate())
            assertEquals(1, calls)
        }

    @Test
    fun `앱 버전을 몰라도 426 화면의 버튼은 링크를 받는다`() =
        runTest {
            val api = FakeApi { policy(null, null) }
            val repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config(appVersion = "local"))
            repository.onAppUpdateRequired()

            assertEquals(STORE_URL, repository.storeUrlForUpdate())
            assertEquals(AppUpdateRequirement.REQUIRED, repository.state.value.requirement)
        }

    @Test
    fun `조회 중에 426을 받아 판정을 버려도 받은 스토어 링크는 남긴다`() =
        runTest {
            var calls = 0
            lateinit var repository: AppUpdateRepositoryImpl
            val api =
                SuspendingApi {
                    calls++
                    // 앞뒤 전환 때 함께 나간 다른 요청이 매번 426을 받는 경우.
                    repository.onAppUpdateRequired()
                    policy(null, null)
                }
            repository = AppUpdateRepositoryImpl(api, FakeDismissalStore(), config())

            repository.refresh()

            assertEquals(AppUpdateState(AppUpdateRequirement.REQUIRED, STORE_URL), repository.state.value)
            assertEquals(STORE_URL, repository.storeUrlForUpdate())
            assertEquals(2, calls)
        }

    @Test
    fun `조회하는 사이 권장 안내를 닫으면 그 응답으로 다시 띄우지 않는다`() =
        runTest {
            val store = FakeDismissalStore()
            val repository = AppUpdateRepositoryImpl(FakeApi { policy(null, "1.12.0") }, store, config())
            repository.refresh()
            assertEquals(AppUpdateRequirement.RECOMMENDED, repository.state.value.requirement)

            val gate = CompletableDeferred<Unit>()
            store.readGate = gate
            val reading = launch { repository.refresh() }
            runCurrent()
            repository.dismissRecommendation()
            gate.complete(Unit)
            reading.join()

            assertEquals(AppUpdateRequirement.NONE, repository.state.value.requirement)
        }

    private fun repository(response: Response<AppVersionPolicyDto>) =
        AppUpdateRepositoryImpl(FakeApi { response }, FakeDismissalStore(), config())

    private fun policy(
        minimum: String?,
        recommended: String?,
    ): Response<AppVersionPolicyDto> = Response.success(AppVersionPolicyDto(minimum, recommended, STORE_URL))

    private fun config(appVersion: String = "1.11.0") =
        DataLayerConfig(
            apiBaseUrl = "https://fixture.invalid/",
            isDebugBuild = true,
            appVersion = appVersion,
            webBaseUrl = "https://fixture.invalid",
        )

    private class FakeApi(
        private val respond: () -> Response<AppVersionPolicyDto>,
    ) : AppVersionPolicyApi {
        override suspend fun androidPolicy(): Response<AppVersionPolicyDto> = respond()
    }

    private class SuspendingApi(
        private val respond: suspend () -> Response<AppVersionPolicyDto>,
    ) : AppVersionPolicyApi {
        override suspend fun androidPolicy(): Response<AppVersionPolicyDto> = respond()
    }

    private fun dismissedAt(
        version: String,
        atMillis: Long,
    ) = RecommendationDismissal(requireNotNull(AppVersion.parse(version)), atMillis)

    private class FakeDismissalStore(
        var dismissal: RecommendationDismissal? = null,
    ) : RecommendationDismissalStore {
        /** 정해 두면 기록을 읽는 도중 멈춘다. 읽은 뒤에 닫는 경쟁을 만든다. */
        var readGate: CompletableDeferred<Unit>? = null

        override suspend fun lastDismissal(): RecommendationDismissal? {
            val read = dismissal
            readGate?.await()
            return read
        }

        override suspend fun record(dismissal: RecommendationDismissal) {
            this.dismissal = dismissal
        }
    }

    private companion object {
        const val STORE_URL = "https://play.google.com/store/apps/details?id=app.manyak"
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
