package top.tcyeee.bookmarkify.utils

import cn.hutool.core.io.FileUtil
import cn.hutool.core.util.IdUtil
import com.aliyun.oss.OSS
import org.springframework.web.multipart.MultipartFile
import com.aliyun.oss.OSSClientBuilder
import com.aliyun.oss.model.GeneratePresignedUrlRequest
import com.aliyun.oss.model.GetObjectRequest
import com.aliyun.oss.model.ListObjectsV2Request
import com.aliyun.oss.model.OSSObject
import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import top.tcyeee.bookmarkify.config.exception.CommonException
import top.tcyeee.bookmarkify.config.exception.ErrorType
import top.tcyeee.bookmarkify.entity.enums.FileType
import java.io.InputStream
import java.net.URI

/**
 * @author tcyeee
 * @date 12/29/25 13:43
 */
@Component
class OssUtils {

    @Value("\${bookmarkify.aliyun.oss.endpoint}")
    private lateinit var endpoint: String

    @Value("\${bookmarkify.aliyun.oss.access-key-id}")
    private lateinit var accessKeyId: String

    @Value("\${bookmarkify.aliyun.oss.access-key-secret}")
    private lateinit var accessKeySecret: String

    @Value("\${bookmarkify.aliyun.oss.bucket-name}")
    private lateinit var bucketName: String

    @Value("\${bookmarkify.aliyun.oss.domain-name}")
    private lateinit var domainName: String

    /**
     * 自建缓存代理的域名。留空 = 关闭该特性，一切按签名直连 OSS 走（见 [initProxyDomain]）。
     */
    @Value("\${bookmarkify.aliyun.oss.proxy-domain:}")
    private var proxyDomainName: String = ""

    /**
     * 初始化OSS客户端及域名配置
     */
    @PostConstruct
    fun init() {
        log.debug("[init] 初始化OSS客户端: endpoint={}, bucket={}", endpoint, bucketName)
        ossClient = OSSClientBuilder().build(endpoint, accessKeyId, accessKeySecret)
        bucket = bucketName
        initDomain(endpoint, domainName, bucketName)
        initProxyDomain(proxyDomainName)
        log.debug("[init] OSS客户端初始化完成, domain={}, proxyDomain={}", domain, proxyDomain)
    }

    /**
     * 容器销毁时关闭OSS客户端
     */
    @PreDestroy
    fun destroy() {
        log.debug("[destroy] 关闭OSS客户端")
        ossClient.shutdown()
        log.debug("[destroy] OSS客户端已关闭")
    }

    companion object {
        private val log = LoggerFactory.getLogger(OssUtils::class.java)
        private lateinit var ossClient: OSS
        private lateinit var bucket: String
        private lateinit var domain: String
        private lateinit var customDomain: String

        /**
         * 自建缓存代理的根地址（形如 `https://bookmarkify.viii.me`），空串表示未启用。
         *
         * 不用 lateinit：这东西缺省就该是"关闭"，而不是"没初始化就炸"。[initDomain] 是被单测
         * 直接调用的，跟着加一个必须初始化的字段会让那些用例全红。
         */
        private var proxyDomain: String = ""

        /**
         * 代理挂载的路径前缀。对应 nginx 里那个 `location ^~ /oss/`。
         *
         * 用前缀而不是直接挂域名根下，是为了让这层能寄生在**任何一个已有 vhost** 上而不跟它
         * 打架 —— 生产配置挂在 `bookmarkify.viii.me` 上（那里的 `location /` 是 Nuxt 静态站）。
         * 日后若把 `cdn.viii.me` 从 OSS 迁到我方 nginx，这个前缀同样让"代理"与
         * "签名地址原样透传给 OSS"两条路可以共存于一个域名下。
         */
        const val OSS_PROXY_PATH: String = "/oss"

        /** 常规对象的签名有效期。key 可能被覆盖写，所以不能签太久 */
        const val DEFAULT_TTL_MILLIS: Long = 3600 * 1000

        /**
         * 内容寻址对象的签名有效期。
         *
         * 这类 key 由字节的 sha256 得出，内容永不改变 —— 换句话说 URL 不存在"过期后指向别的
         * 东西"的风险，短有效期换不来任何正确性，只是白白削掉缓存命中率。配合
         * [signWithResize] 的窗口对齐，同一天内同一张图拿到的是逐字节相同的 URL。
         */
        const val IMMUTABLE_TTL_MILLIS: Long = 24 * 3600 * 1000

        /**
         * 页面封面的渲染宽度（CSS 像素）。
         *
         * 详情面板本身只有几百 px 宽，640 已覆盖 2x 屏。截图原图是 1280 宽，缩一半正好，
         * 也避免把一张一百多 KB 的图整份塞给前端。见 [signCover]。
         */
        const val COVER_WIDTH: Int = 640

        /**
         * 阿里云 OSS 图片处理(IMG)**能作为输入**的格式。
         *
         * 不在此列的字节带上 `x-oss-process=image/resize` 会直接 400
         * （`This image format is not supported`，EC 0040-00000005）—— 注意不是回退成原图，
         * 是整个请求失败、前端拿到一张碎图。所以这份名单是白名单而非黑名单：认不出的格式
         * 宁可不缩放（多下几 KB），也好过把图渲染没了。
         *
         * 两个常见的落选者，都恰好是站点图标最爱用的格式：
         * - **SVG** —— 矢量图本就与分辨率无关，[SiteAssetEntity.isVector] 一路带着这个信息
         * - **ICO** —— `/favicon.ico` 的默认格式，`isVector` 为 false，历史上一直漏在守卫外面
         */
        private val IMG_PROCESSABLE_MIME = setOf(
            "image/jpeg", "image/jpg", "image/pjpeg",
            "image/png", "image/apng",
            "image/bmp", "image/gif", "image/webp",
            "image/tiff", "image/heic", "image/avif",
        )

        /** 无扩展名可依时的兜底：这些后缀同样进不了 OSS 图片处理 */
        private val IMG_UNPROCESSABLE_EXT = setOf("svg", "ico", "cur")

        /**
         * 这份字节能不能交给 OSS 图片处理缩放。
         *
         * 判据优先级是 `isVector` → `mime` → 扩展名，逐级降低可信度：
         * - `mime` 由 scrapper 按**文件魔数**嗅探得出（`pipeline.rs::sniff_mime`），比响应头和
         *   URL 后缀都可靠，是首选依据
         * - `mime` 为空只可能是改造前写入、从未记过这一列的存量行；此时退回看 key 的扩展名。
         *   这层兜底在 key 改成内容寻址（无扩展名）后对新数据已不起作用，留着只为存量
         */
        fun canImageProcess(mime: String?, isVector: Boolean = false, objectName: String? = null): Boolean {
            if (isVector) return false
            val m = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            if (m != null) return m in IMG_PROCESSABLE_MIME
            val ext = objectName?.substringAfterLast('/')?.substringAfterLast('.', "")?.lowercase()
            return ext !in IMG_UNPROCESSABLE_EXT
        }

        /**
         * 把目标宽高翻译成 OSS 的 `image/resize` 处理参数；两边都没给则返回 null（不处理）。
         *
         * **宽高都给 = 要精确尺寸**（图标是方的），用 `m_fill` 填充裁剪；
         * **只给一边 = 要"限到这个宽/高、比例不动"**，用 `m_lfit`。页面封面走后者 —— 拿
         * `m_fill` 把 1280×720 裁成 640×640 会砍掉两侧各一半，正好毁掉"这个页面长什么样"
         * 这个唯一用途。
         *
         * 抽成公开函数是因为现在有两个消费者：签名直连那条路（[signWithResize]）和缓存代理
         * 回源那条路（`InternalAssetController`）。同一个 key 在两条路上必须缩出**逐字节相同**
         * 的图，否则切换开关时全站图片会集体变一次样；各写一份迟早会漂。
         */
        fun resizeStyle(width: Int?, height: Int?): String? {
            val w = width?.takeIf { it > 0 }
            val h = height?.takeIf { it > 0 }
            if (w == null && h == null) return null
            return buildString {
                append("image/resize,").append(if (w != null && h != null) "m_fill" else "m_lfit")
                w?.let { append(",w_").append(it) }
                h?.let { append(",h_").append(it) }
            }
        }

        /**
         * 直接取回一个对象的字节流，可选带图片处理。**缓存代理回源专用。**
         *
         * 走 SDK 而不是签个 URL 再自己 HTTP 拉一遍：SDK 手里就有 AK，私有桶本来就读得动，
         * 于是整条链路不需要给桶加任何 Bucket Policy —— 这正是选这个方案的理由。
         *
         * 失败返回 null 而不是抛：调用方要把它翻译成 HTTP 状态码，而 nginx 那边对 4xx/5xx
         * 只缓存 1 分钟，一次抽风不会被钉死。
         */
        fun fetchObject(objectKey: String, process: String? = null): OSSObject? =
            runCatching {
                ossClient.getObject(GetObjectRequest(bucket, objectKey).apply {
                    if (!process.isNullOrBlank()) this.process = process
                })
            }.onFailure {
                log.warn("[fetchObject] 读取失败: key={}, process={}, err={}", objectKey, process, it.message)
            }.getOrNull()

        /**
         * 解析配置生成访问域名（支持自定义域名）
         */
        fun initDomain(endpoint: String, domainConfig: String, bucketName: String) {
            log.debug("[initDomain] endpoint={}, domainConfig={}, bucketName={}", endpoint, domainConfig, bucketName)
            val protocol = if (endpoint.startsWith("https://")) "https://" else "http://"
            if (domainConfig.isNotBlank()) {
                val d = if (domainConfig.startsWith("http")) domainConfig
                else "$protocol$domainConfig"
                domain = d.removeSuffix("/")
                customDomain = domain
                log.debug("[initDomain] 使用自定义域名: domain={}", domain)
            } else {
                val rawEndpoint = endpoint.removePrefix(protocol)
                domain = "$protocol$bucketName.$rawEndpoint"
                customDomain = ""
                log.debug("[initDomain] 使用默认OSS域名: domain={}", domain)
            }
        }

        /**
         * 配置自建缓存代理的根地址。空配置 = 关闭，[signAsset] 一律签直连 OSS 的链接。
         */
        fun initProxyDomain(config: String) {
            val v = config.trim().removeSuffix("/")
            proxyDomain = when {
                v.isBlank() -> ""
                v.startsWith("http://") || v.startsWith("https://") -> v
                else -> "https://$v"
            }
            log.debug("[initProxyDomain] config={}, proxyDomain={}", config, proxyDomain)
        }

        /**
         * 拼一条走自建缓存代理的地址：**没有签名，因而永不变化**。
         *
         * 这正是它存在的全部意义。签名链接哪怕做了窗口对齐，URL 仍会随窗口滚动而改变，于是
         * 浏览器缓存每个窗口失效一次、每次失效都要回源 —— 而回源的每一次都是一笔按次计费的
         * OSS GET 请求 + 一次图片处理。去掉签名之后 URL 逐字节恒定，浏览器可以 `immutable`
         * 缓存一年，重复访问产生的 OSS 请求数是 **0**，连打到自家 nginx 的请求都没有。
         *
         * 安全模型随之从"签名限时"换成"key 不可猜"：能路由到这里的只有 [OssObjectEntity.immutable]
         * 为真的对象，其 key 要么是 `sha256(字节)`、要么是随机 UUID，都是 128 bit 以上的熵，
         * 猜不出来。桶本身仍是 private-read，nginx 是唯一被授权的读取方。这个取舍是有意的，
         * 别把可枚举的 key（例如自增 id、用户名）接进这条路径。
         *
         * 尺寸以 `w`/`h` 明文传出，由 nginx 侧的**白名单**翻译成 `x-oss-process`。白名单
         * 必须与本类实际签发的尺寸保持一致，否则那一档会退化成原图直出（能看，只是没缩放）——
         * 刻意做成这个方向的降级：漏配的代价是多下几 KB，而不是一张碎图。
         */
        private fun proxyUrl(key: String, width: Int?, height: Int?): String = buildString {
            append(proxyDomain).append(OSS_PROXY_PATH).append('/').append(key)
            val params = listOfNotNull(width?.let { "w=$it" }, height?.let { "h=$it" })
            if (params.isNotEmpty()) append('?').append(params.joinToString("&"))
        }

        /**
         * 把一条**资产引用**转成前端可直接用的限时签名地址。
         *
         * 这是全项目唯一该被展示层调用的入口。它要处理两种形态：
         * - **裸 object key**（scrapper 新契约的 `storageKey`，以及本服务自己写入的路径）
         * - **完整 URL**（`site_asset.storage_url` 里的存量数据，scrapper 改造前写入的）
         *
         * 分流依据只有"是不是以 http(s):// 开头"这一条，因此新旧两种形态可以在库里长期共存，
         * 不需要数据迁移、不需要停机，也不要求两个服务同时上线。
         *
         * 非本服务 OSS 的外链（例如资产只做了 PROBE、库里存的是源站地址）原样返回 —— 那种
         * 地址本来就是公开可访问的，签名反而会破坏它。
         *
         * **缩不缩放由这里统一决定，调用方不要自己判断。** 只要把已知的 [mime] / [isVector]
         * 如实传进来即可 —— "哪些格式 OSS 能处理"是存储层的知识，散到各个展示层去重复判断，
         * 结果就是每处各漏一种格式（ICO 就是这么漏了很久的）。
         *
         * @param ref object key 或完整 URL
         * @param size 期望的目标边长；null 或 <=0 表示不缩放。传了也未必生效 —— 见 [canImageProcess]
         * @param immutable 该对象的字节是否永不改变（内容寻址的对象即是）。为 true 时签发
         *   [IMMUTABLE_TTL_MILLIS] 的长效链接：对象不会变，短有效期换不来任何正确性，只是
         *   让浏览器和 CDN 更频繁地 cache miss，而每次回源都要付一次按次计费的 OSS 图片处理
         * @param mime 该对象的实际 MIME（scrapper 按魔数嗅探，或用户上传时的 content-type）
         * @param isVector 是否矢量图
         */
        fun signAsset(
            ref: String?,
            size: Int? = null,
            immutable: Boolean = false,
            mime: String? = null,
            isVector: Boolean = false,
            height: Int? = size,
        ): String? {
            val raw = ref?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val key = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
                // 存量完整 URL：只有指向我们自己的桶才有 key 可言，外链原样返回
                runCatching { ownOssObjectKey(URI(raw).toURL()) }.getOrNull() ?: return raw
            } else {
                raw.removePrefix("/").substringBefore("?")
            }
            if (key.isBlank()) return raw
            val processable = canImageProcess(mime, isVector, key)
            val w = size?.takeIf { it > 0 && processable }
            val h = height?.takeIf { it > 0 && processable }

            // 启用自建缓存代理时，不可变对象改走代理：URL 不含签名，因而永不变化，浏览器可以
            // 缓存一年，OSS 侧每个 (key,尺寸) 一辈子只被读一次、只被处理一次。
            // **只放不可变对象过去**是这条分支唯一的安全前提 —— 代理下发的
            // `Cache-Control: immutable` 是不可撤销的承诺，一个会被原地覆盖的 key（截图走的
            // SOURCE_URL 寻址）走到这里，改动会被浏览器和 nginx 一起钉死，且没有任何办法让
            // 已发出去的 URL 失效。可变对象继续走签名直连，短有效期在那边是**有用**的。
            if (immutable && proxyDomain.isNotBlank()) {
                return proxyUrl(key, w, h).also { log.debug("[signAsset] 走缓存代理: {}", it) }
            }

            val ttl = if (immutable) IMMUTABLE_TTL_MILLIS else DEFAULT_TTL_MILLIS
            return runCatching { signWithResize(key, w, h, ttl) }
                .onFailure { log.warn("[signAsset] 签名失败, 回退原值: ref={}, err={}", raw, it.message) }
                .getOrDefault(raw)
        }

        /**
         * 页面封面的签名地址：**只限宽，不限高**。
         *
         * 图标是方的，[signAsset] 默认把 `size` 同时当宽高用（`m_fill` 会裁成正方形）。封面
         * 不能这么处理 —— 一张 1280×720 的截图被裁成 640×640，等于把两侧砍掉一半，正好毁掉
         * "这个页面长什么样"这个唯一的用途。这里只给 `w_`，让高度按原始比例缩放。
         */
        fun signCover(
            ref: String?,
            width: Int = COVER_WIDTH,
            mime: String? = null,
            immutable: Boolean = false,
        ): String? = signAsset(ref, size = width, mime = mime, height = null, immutable = immutable)


        /**
         * 若 [parsedUrl] 指向本服务自己的 OSS（自定义域名或默认 OSS 域名），返回其对象 key；否则返回 null。
         * 命中时可直接用 SDK 读取，绕开自定义域名公网 HTTPS 的证书校验问题。
         */
        fun ownOssObjectKey(parsedUrl: java.net.URL): String? {
            val host = parsedUrl.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            // 代理域名也算"自己家"：一条代理地址若被回灌进来（存量 storage_url、或前端把签好的
            // 地址原样传回），要能还原出 key，而不是被当成外链原样返回
            val ownHosts = listOfNotNull(
                customDomain.takeIf { it.isNotBlank() },
                proxyDomain.takeIf { it.isNotBlank() },
                domain,
            ).mapNotNull { runCatching { URI(it).host?.lowercase() }.getOrNull() }
            // 存量完整 URL 仍按对象 key 重新签发。旧主站只在 /oss/ 下代理图片。
            val legacyAsset = host == "cdn.bookmarkify.cc" ||
                (host == "bookmarkify.cc" && parsedUrl.path.startsWith("$OSS_PROXY_PATH/"))
            if (host !in ownHosts && !legacyAsset) return null
            return parsedUrl.path.removePrefix("/")
                .removePrefix("${OSS_PROXY_PATH.removePrefix("/")}/")
                .substringBefore("?")
                .takeIf { it.isNotBlank() }
        }

        private fun upload(inputStream: InputStream, path: String) =
            runCatching { ossClient.putObject(bucket, path, inputStream) }
                .getOrElse { throw CommonException(ErrorType.E224, it.message) }
                .also { log.debug("[upload] OSS存储成功: bucket={}, path={}", bucket, path) }

        /**
         * 列出某前缀下的**全部** object key 及其字节数。
         *
         * 这是对账任务（`FILE-SYSTEM-REFACTOR.md` P2）唯一的桶侧数据源，也是整套治理方案里
         * 不可替代的一环：账本与桶之间没有事务 —— scrapper 先 PUT 再由 API 落行，中间任何一步
         * 失败都会在桶里留下一个**库里无人知晓**的对象。这类孤儿只能从桶这一侧发现，
         * 任何纯数据库的手段都看不见它们。
         *
         * 自动翻页到底（每页 1000 条），返回 key → 字节数。
         *
         * @param maxKeys 安全阀：扫到这么多对象就停下并记警告。桶失控时不至于把整个列表读进堆里
         */
        fun listAllObjects(prefix: String, maxKeys: Int = 200_000): Map<String, Long> {
            val result = LinkedHashMap<String, Long>()
            var token: String? = null
            do {
                val request = ListObjectsV2Request(bucket).apply {
                    this.prefix = prefix
                    this.maxKeys = 1000
                    this.continuationToken = token
                }
                val page = ossClient.listObjectsV2(request)
                page.objectSummaries.forEach { result[it.key] = it.size }
                token = page.nextContinuationToken
                if (result.size >= maxKeys) {
                    log.warn("[listAllObjects] 达到安全上限，提前结束: prefix={}, scanned={}", prefix, result.size)
                    return result
                }
            } while (page.isTruncated)
            log.debug("[listAllObjects] prefix={}, objects={}", prefix, result.size)
            return result
        }

        /**
         * 删除OSS对象（用于替换旧文件，如头像/背景图重新上传后清理旧文件）
         * 失败仅记录警告，不抛异常：不应因清理旧文件失败而影响主流程（新文件已上传成功）
         */
        fun delete(path: String) {
            runCatching { ossClient.deleteObject(bucket, path) }
                .onFailure { log.warn("[delete] OSS对象删除失败: bucket={}, path={}, error={}", bucket, path, it.message) }
        }

        /**
         * 生成带缩放样式的限时访问链接
         *
         * 过期时间**向下对齐到窗口边界**：直接用 `now + TTL` 会让同一个对象每次请求都得到不同的
         * URL（query 里的 Expires/Signature 都变），浏览器与 CDN 因此永远 cache miss —— 同一个
         * 图标每刷新一次就回源一次，而每次回源都会触发一次按次计费的 OSS 图片处理。对齐之后，
         * 同一窗口内重复调用返回**逐字节相同**的 URL，缓存才谈得上命中。
         *
         * 代价是实际有效期在 `[TTL/2, TTL]` 之间浮动（取决于落在窗口的哪个位置），所以窗口
         * 取一半 TTL、再补满一个 TTL，保证任何时刻签出的链接至少还有 [expirationMillis] 可用。
         *
         * @param objectName OSS对象名（不含域名）
         * @param width 目标宽度（null/<=0 表示不限制）
         * @param height 目标高度（null/<=0 表示不限制）
         * @param expirationMillis 最短剩余有效期（毫秒）
         */
        fun signWithResize(
            objectName: String,
            width: Int? = null,
            height: Int? = null,
            expirationMillis: Long = DEFAULT_TTL_MILLIS
        ): String {
            log.debug("[signWithResize] objectName={}, width={}, height={}, expirationMillis={}", objectName, width, height, expirationMillis)
            return try {
                val window = (expirationMillis / 2).coerceAtLeast(1)
                val alignedNow = System.currentTimeMillis() / window * window
                val expiration = java.util.Date(alignedNow + window + expirationMillis)
                val request = GeneratePresignedUrlRequest(bucket, objectName).apply {
                    this.expiration = expiration
                    // 兜底守卫：OSS 图片处理不支持 SVG/ICO，带 image/resize 会返回
                    // "This image format is not supported" (EC 0040-00000005)，且是整个请求失败
                    // 而非回退原图。这层只能看扩展名（此处拿不到 mime），内容寻址的 key 没有扩展名，
                    // 所以真正的判断在 signAsset 里按 mime 做 —— 这里只保护还在按扩展名命名的路径
                    // (如 defaultImgBacById、resizeAndSignImg)。
                    val processable = canImageProcess(mime = null, objectName = objectName)
                    resizeStyle(width, height)
                        ?.takeIf { processable }
                        ?.let {
                            this.process = it
                            log.debug("[signWithResize] 添加缩放样式: process={}", it)
                        }
                }

                val url = ossClient.generatePresignedUrl(request)
                val query = url.query
                if (customDomain.isNotBlank()) {
                    buildString {
                        append(customDomain)
                        append(url.path)
                        if (!query.isNullOrBlank()) append("?").append(query)
                    }.also { log.debug("[signWithResize] 使用自定义域名生成URL: {}", it) }
                } else {
                    url.toString().also { log.debug("[signWithResize] 使用OSS默认域名生成URL: {}", it) }
                }
            } catch (e: Exception) {
                throw CommonException(ErrorType.E221, e.message)
            }
        }


        /**
         * 根据对象路径生成带缩放参数的限时访问链接
         *
         * @param path OSS对象路径或完整URL
         * @param width 目标宽度（<=0则不限定）
         * @param height 目标高度（<=0则不限定）
         */
        fun resizeAndSignImg(path: String, width: Int, height: Int): String {
            log.debug("[resizeAndSignImg] path={}, width={}, height={}", path, width, height)
            val objectName = runCatching { URI(path).path.removePrefix("/") }
                .getOrElse { path.removePrefix("/") }
                .substringBefore("?")
                .takeIf { it.isNotBlank() } ?: throw CommonException(ErrorType.E223, "path:$path")
            log.debug("[resizeAndSignImg] 解析objectName={}", objectName)
            return signWithResize(objectName, width.takeIf { it > 0 }, height.takeIf { it > 0 })
        }

        /**
         * 上传用户文件（头像/背景图）到OSS，包含类型和大小校验
         *
         * @param file 上传的文件
         * @param fileType 文件类型（含大小限制和目标路径）
         * @return Pair(currentName: UUID文件名, ext: 后缀)，由调用方拼成 object key 并记入账本
         */
        fun uploadUserFile(file: MultipartFile, fileType: FileType): Pair<String, String> {
            log.debug("[uploadUserFile] fileType={}, fileName={}, contentType={}, size={}", fileType, file.originalFilename, file.contentType, file.size)
            file.contentType?.startsWith(fileType.type)
                ?.let { if (!it) throw CommonException(ErrorType.E103) }
            if (file.size > fileType.limit) throw CommonException(ErrorType.E104)

            val ext = FileUtil.extName(file.originalFilename ?: throw CommonException(ErrorType.E227))
                .replace(Regex("[^a-zA-Z0-9]"), "").lowercase()
                .also {
                    log.debug("[uploadUserFile] 文件后缀: ext={}", it)
                    if (it.isEmpty() || it.length > 10) throw CommonException(ErrorType.E226)
                }

            val uuid = IdUtil.fastUUID()
            val path = "${fileType.folder}/$uuid.$ext"
            log.debug("[uploadUserFile] 开始上传: path={}", path)
            upload(file.inputStream, path)
            log.debug("[uploadUserFile] 上传成功: uuid={}, ext={}", uuid, ext)
            return Pair(uuid, ext)
        }

        fun defaultImgBacById(linkId: String): String {
            log.debug("[defaultImgBacById] linkId={}", linkId)
            return buildString {
                append(FileType.BACKGROUND.folder)
                append("/")
                append(linkId)
                append(".png")
            }.let { signWithResize(it) }
        }
    }
}
