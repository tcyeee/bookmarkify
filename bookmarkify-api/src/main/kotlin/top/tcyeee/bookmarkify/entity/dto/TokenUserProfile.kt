package top.tcyeee.bookmarkify.entity.dto

import top.tcyeee.bookmarkify.entity.UserAdminVO
import java.time.LocalDateTime

data class TokenUserSummary(val users: Long, val queryingUsers: Long, val queries: Long)

data class TokenUserProfile(
    val uid: String,
    val lastAccessAt: LocalDateTime,
    val queries: Long,
    val queryDays: Long,
) {
    var user: UserAdminVO? = null
}

data class TokenUserProfilePage(
    val summary: TokenUserSummary,
    val records: List<TokenUserProfile>,
    val currentPage: Int,
)
