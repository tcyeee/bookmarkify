package top.tcyeee.bookmarkify.controller.admin

import cn.dev33.satoken.annotation.SaCheckRole
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import top.tcyeee.bookmarkify.server.admin.TokenUserProfileService

@RestController
@SaCheckRole(value = ["ADMIN"], type = "ADMIN")
@RequestMapping("/admin/token-users")
class AdminTokenUserController(private val service: TokenUserProfileService) {
    @GetMapping
    fun profiles(
        @RequestParam(defaultValue = "30") days: Int,
        @RequestParam(defaultValue = "1") currentPage: Int,
        @RequestParam(defaultValue = "20") pageSize: Int,
    ) = service.profiles(days, currentPage, pageSize)
}
