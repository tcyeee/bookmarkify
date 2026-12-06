package top.tcyeee.bookmarkify.mapper

import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import top.tcyeee.bookmarkify.entity.dto.TokenUserProfile
import top.tcyeee.bookmarkify.entity.dto.TokenUserSummary
import java.time.LocalDateTime

// 先按用户分别聚合，避免多个令牌放大查询次数。查询日志在令牌撤销后依然有效。
private const val PROFILES = """
    WITH verified AS (
        SELECT uid, MAX(last_used_at) AS last_verified
        FROM access_token WHERE last_used_at >= #{since} GROUP BY uid
    ), queried AS (
        SELECT uid, MAX(create_time) AS last_query, COUNT(*) AS queries,
               COUNT(DISTINCT create_time::date) AS query_days
        FROM user_behavior_log
        WHERE behavior_type = 'QUERY_BY_TOKEN' AND create_time >= #{since}
        GROUP BY uid
    ), profiles AS (
        SELECT uid, GREATEST(last_verified, last_query) AS last_access_at,
               COALESCE(queries, 0) AS queries, COALESCE(query_days, 0) AS query_days
        FROM verified FULL JOIN queried USING (uid)
    )
"""

@Mapper
interface TokenUserProfileMapper {
    @Select(PROFILES + """
        SELECT COUNT(*) AS users, COUNT(*) FILTER (WHERE queries > 0) AS querying_users,
               COALESCE(SUM(queries), 0)::bigint AS queries
        FROM profiles
    """)
    fun summary(@Param("since") since: LocalDateTime): TokenUserSummary

    @Select(PROFILES + """
        SELECT uid, last_access_at, queries, query_days FROM profiles
        ORDER BY last_access_at DESC, uid LIMIT #{limit} OFFSET #{offset}
    """)
    fun list(@Param("since") since: LocalDateTime, @Param("limit") limit: Int,
             @Param("offset") offset: Long): List<TokenUserProfile>
}
