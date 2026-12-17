package kz.innlab.starter.notification

import kz.innlab.starter.notification.model.PushTargetType
import kz.innlab.starter.notification.service.PushJob
import kz.innlab.starter.notification.service.PushTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.UUID

/** A PushJob must survive the JSON round trip a broker puts it through, variant included. */
class PushJobSerializationTest {

    private val mapper = jacksonObjectMapper()

    @Test
    fun `every push job variant reads back as itself`() {
        val jobs = listOf(
            PushJob.ToTarget(UUID.randomUUID(), PushTarget("fid-1", PushTargetType.FID), "t", "b", mapOf("k" to "v")),
            PushJob.Multicast(UUID.randomUUID(), listOf(PushTarget("tok-1"), PushTarget("tok-2")), "t", "b"),
            PushJob.ToTopic(UUID.randomUUID(), "news", "t", "b")
        )
        jobs.forEach { job ->
            val json = mapper.writeValueAsString(job)
            assertThat(mapper.readValue(json, PushJob::class.java)).isEqualTo(job)
        }
    }
}
