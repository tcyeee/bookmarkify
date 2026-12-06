package top.tcyeee.bookmarkify.server.admin

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import top.tcyeee.bookmarkify.config.exception.CommonException
import top.tcyeee.bookmarkify.config.exception.ErrorType
import top.tcyeee.bookmarkify.entity.dto.TokenUserProfilePage
import top.tcyeee.bookmarkify.mapper.TokenUserProfileMapper
import java.time.LocalDate

@Service
class TokenUserProfileService(
    private val mapper: TokenUserProfileMapper,
    private val users: AdminUserViewAssembler,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun profiles(days: Int, currentPage: Int, pageSize: Int): TokenUserProfilePage {
        if (days !in 1..90 || currentPage < 1 || pageSize !in 1..100) throw CommonException(ErrorType.E102)
        val since = LocalDate.now().minusDays(days - 1L).atStartOfDay()
        val summary = mapper.summary(since)
        if (summary.users == 0L) return TokenUserProfilePage(summary, emptyList(), 1)

        val page = minOf(currentPage.toLong(), (summary.users - 1) / pageSize + 1).toInt()
        val records = mapper.list(since, pageSize, (page - 1L) * pageSize)
        val byUid = users.findByIds(records.map { it.uid })
        records.forEach { it.user = byUid[it.uid] }
        return TokenUserProfilePage(summary, records, page)
    }
}
