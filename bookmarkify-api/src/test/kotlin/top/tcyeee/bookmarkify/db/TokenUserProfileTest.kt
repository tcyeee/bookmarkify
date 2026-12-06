package top.tcyeee.bookmarkify.db

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.ibatis.mapping.Environment
import org.apache.ibatis.session.Configuration
import org.apache.ibatis.session.SqlSessionFactoryBuilder
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory
import org.junit.jupiter.api.Test
import top.tcyeee.bookmarkify.entity.dto.TokenUserSummary
import top.tcyeee.bookmarkify.mapper.TokenUserProfileMapper
import java.time.LocalDate
import kotlin.test.assertEquals

class TokenUserProfileTest {
    @Test
    fun `authenticated users and historical queries form one profile per user`() {
        EmbeddedPostgres.start().use { pg ->
            val config = Configuration(Environment("test", JdbcTransactionFactory(), pg.postgresDatabase))
            config.isMapUnderscoreToCamelCase = true
            config.addMapper(TokenUserProfileMapper::class.java)
            SqlSessionFactoryBuilder().build(config).openSession().use { session ->
                session.connection.createStatement().use { statement ->
                    statement.execute("""
                        CREATE TEMP TABLE access_token (uid text, last_used_at timestamp);
                        CREATE TEMP TABLE user_behavior_log (uid text, behavior_type text, create_time timestamp);
                        INSERT INTO access_token VALUES
                            ('multi', '2026-11-05'), ('multi', '2026-11-04'), ('ping', '2026-11-05'),
                            ('unused', NULL), ('old', '2026-10-31');
                        INSERT INTO user_behavior_log VALUES
                            ('multi', 'QUERY_BY_TOKEN', '2026-11-01'), ('multi', 'QUERY_BY_TOKEN', '2026-11-01'),
                            ('multi', 'QUERY_BY_TOKEN', '2026-11-02'), ('multi', 'QUERY_BY_TOKEN', '2026-10-30'),
                            ('revoked', 'QUERY_BY_TOKEN', '2026-11-03'), ('unused', 'CREATE_ACCESS_TOKEN', '2026-11-05');
                    """)
                }
                val mapper = session.getMapper(TokenUserProfileMapper::class.java)
                val since = LocalDate.parse("2026-11-01").atStartOfDay()
                assertEquals(TokenUserSummary(3, 2, 4), mapper.summary(since))
                val first = mapper.list(since, 2, 0)
                assertEquals(listOf("multi", "ping"), first.map { it.uid })
                assertEquals(listOf(3L, 0L), first.map { it.queries })
                assertEquals(listOf(2L, 0L), first.map { it.queryDays })
                assertEquals(since.plusDays(4), first.first().lastAccessAt)
                assertEquals("revoked", mapper.list(since, 2, 2).single().uid)
                assertEquals(TokenUserSummary(0, 0, 0), mapper.summary(since.plusMonths(1)))
            }
        }
    }
}
