package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Http;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 错误日志分析：收集最近的启动器日志、游戏日志、崩溃报告，调用 OpenAI 兼容接口分析。
 *
 * <p>支持 DeepSeek / OpenAI / 自定义 OpenAI 兼容服务，API 密钥保存在本机
 * launcher_config.json 里；密钥只用于 Authorization 请求头，不会写进日志。</p>
 */
public final class AiLogAnalyzer {

    public static final String KEY_ENABLED = "ai_analysis_enabled";
    public static final String KEY_API_KEY = "ai_api_key";
    public static final String KEY_BASE_URL = "ai_base_url";
    public static final String KEY_MODEL = "ai_model";
    public static final String KEY_PROVIDER = "ai_provider";

    public static final String PROVIDER_DEEPSEEK = "DeepSeek";
    public static final String PROVIDER_OPENAI = "OpenAI";
    public static final String PROVIDER_QWEN = "通义千问（阿里云百炼）";
    public static final String PROVIDER_ZHIPU = "智谱 GLM";
    public static final String PROVIDER_KIMI = "Kimi（月之暗面）";
    public static final String PROVIDER_SILICONFLOW = "硅基流动 SiliconFlow";
    public static final String PROVIDER_DOUBAO = "豆包（火山方舟）";
    public static final String PROVIDER_OPENROUTER = "OpenRouter";
    public static final String PROVIDER_GROQ = "Groq";
    public static final String PROVIDER_CUSTOM = "自定义（OpenAI 兼容）";

    /** 设置页下拉框里的可选 AI 服务（都是 OpenAI 兼容接口） */
    public static final java.util.List<String> PROVIDERS = java.util.List.of(
            PROVIDER_DEEPSEEK,
            PROVIDER_QWEN,
            PROVIDER_ZHIPU,
            PROVIDER_KIMI,
            PROVIDER_SILICONFLOW,
            PROVIDER_DOUBAO,
            PROVIDER_OPENAI,
            PROVIDER_OPENROUTER,
            PROVIDER_GROQ,
            PROVIDER_CUSTOM);

    private static final String DEFAULT_BASE = "https://api.deepseek.com";
    private static final String DEFAULT_MODEL = "deepseek-chat";
    private static final String SYSTEM_PROMPT =
            "你是 Minecraft 启动器与游戏的故障排查专家。请根据用户提供的启动器日志、"
            + "游戏日志和崩溃报告，用中文回答，结构如下：\n"
            + "1. 最可能的原因（按可能性排序）\n"
            + "2. 关键日志证据（引用日志中的具体行或错误信息）\n"
            + "3. 解决步骤（按优先级，给出可执行的操作）\n"
            + "要求：只根据日志中能看到的信息推断，不要编造不存在的日志；"
            + "如果日志不足以判断，请明确说明还需要什么信息。回答尽量简洁实用。";

    private AiLogAnalyzer() {}

    // ---------------- 配置 ----------------

    public static String provider(Config cfg) {
        String p = cfg == null ? "" : cfg.getString(KEY_PROVIDER);
        if (p == null || p.isBlank()) return PROVIDER_DEEPSEEK;
        return p.trim();
    }

    public static String defaultBaseUrl(String provider) {
        String p = provider == null ? "" : provider;
        return switch (p) {
            case PROVIDER_OPENAI -> "https://api.openai.com/v1";
            case PROVIDER_QWEN -> "https://dashscope.aliyuncs.com/compatible-mode/v1";
            case PROVIDER_ZHIPU -> "https://open.bigmodel.cn/api/paas/v4";
            case PROVIDER_KIMI -> "https://api.moonshot.cn/v1";
            case PROVIDER_SILICONFLOW -> "https://api.siliconflow.cn/v1";
            case PROVIDER_DOUBAO -> "https://ark.cn-beijing.volces.com/api/v3";
            case PROVIDER_OPENROUTER -> "https://openrouter.ai/api/v1";
            case PROVIDER_GROQ -> "https://api.groq.com/openai/v1";
            case PROVIDER_CUSTOM -> "";
            default -> DEFAULT_BASE;
        };
    }

    public static String defaultModel(String provider) {
        String p = provider == null ? "" : provider;
        return switch (p) {
            case PROVIDER_OPENAI -> "gpt-4o-mini";
            case PROVIDER_QWEN -> "qwen-plus";
            case PROVIDER_ZHIPU -> "glm-4-flash";
            case PROVIDER_KIMI -> "moonshot-v1-8k";
            case PROVIDER_SILICONFLOW -> "deepseek-ai/DeepSeek-V3";
            case PROVIDER_DOUBAO -> "";
            case PROVIDER_OPENROUTER -> "openai/gpt-4o-mini";
            case PROVIDER_GROQ -> "llama-3.3-70b-versatile";
            case PROVIDER_CUSTOM -> "";
            default -> DEFAULT_MODEL;
        };
    }

    /** 实际使用的接口地址（留空时按服务商给默认值） */
    public static String baseUrl(Config cfg) {
        if (cfg == null) return DEFAULT_BASE;
        String b = cfg.getString(KEY_BASE_URL);
        if (b == null || b.isBlank()) b = defaultBaseUrl(provider(cfg));
        if (b == null) return "";
        return b.trim();
    }

    /** 实际使用的模型（留空时按服务商给默认值） */
    public static String model(Config cfg) {
        if (cfg == null) return DEFAULT_MODEL;
        String m = cfg.getString(KEY_MODEL);
        if (m == null || m.isBlank()) m = defaultModel(provider(cfg));
        if (m == null) return "";
        return m.trim();
    }

    /** 自动分析开关，缺省为开启（没填密钥时也不会发请求） */
    public static boolean analysisEnabled(Config cfg) {
        if (cfg == null) return false;
        try {
            return !cfg.raw().has(KEY_ENABLED) || cfg.getBoolean(KEY_ENABLED);
        } catch (Exception e) {
            return true;
        }
    }

    /** 是否已经填写了 API 密钥（接口地址 / 模型有默认值） */
    public static boolean isConfigured(Config cfg) {
        if (cfg == null) return false;
        String key = cfg.getString(KEY_API_KEY);
        return key != null && !key.trim().isEmpty();
    }

    /** 是否具备调用 AI 的条件：自动分析开启、有密钥、接口地址与模型都不为空 */
    public static boolean aiReady(Config cfg) {
        if (cfg == null) return false;
        return analysisEnabled(cfg) && isConfigured(cfg)
                && !baseUrl(cfg).isBlank() && !model(cfg).isBlank();
    }

    /** 用已经收集好的日志文本请求 AI，避免重复读取日志文件 */
    public static String analyzeWithLog(Config cfg, String logText, String reason) throws Exception {
        if (cfg == null) throw new IllegalStateException("配置为空");
        String apiKey = cfg.getString(KEY_API_KEY);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException("未配置 AI API 密钥，请到「设置 → AI 错误分析」填写");
        }
        return askAi(apiKey.trim(), baseUrl(cfg), model(cfg), logText, reason);
    }

    /** 把用户填的接口地址补全成 chat/completions 地址 */
    public static String chatEndpoint(String baseUrl) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.isEmpty()) throw new IllegalArgumentException("AI 接口地址为空");
        if (b.endsWith("/chat/completions")) return b;
        // 已经是 .../v1、.../v4 之类的版本根路径
        if (b.matches(".*/v\\d+$")) return b + "/chat/completions";
        return b + "/v1/chat/completions";
    }

    // ---------------- 分析入口 ----------------

    /**
     * 分析错误日志，返回 AI 的中文回答。
     *
     * @throws Exception 网络错误 / API 密钥无效 / 返回异常等，消息可直接展示给用户
     */
    public static String analyze(Config cfg, Path mcDir, String reason) throws Exception {
        if (cfg == null) throw new IllegalStateException("配置为空");
        String apiKey = cfg.getString(KEY_API_KEY);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException("未配置 AI API 密钥，请到「设置 → AI 错误分析」填写");
        }
        String log = collectErrorLog(cfg, mcDir, reason);
        return askAi(apiKey.trim(), baseUrl(cfg), model(cfg), log, reason);
    }

    /**
     * 调用 OpenAI 兼容的 chat/completions 接口。
     *
     * @param apiKey    API 密钥
     * @param baseUrl   接口地址
     * @param model     模型名
     * @param logText   日志内容
     * @param reason    错误场景（如「游戏异常退出 (code 1)」）
     */
    public static String askAi(String apiKey, String baseUrl, String model,
                               String logText, String reason) throws Exception {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("未配置 AI API 密钥，请到「设置 → AI 错误分析」填写");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalStateException("未配置 AI 模型");
        }
        String endpoint = chatEndpoint(baseUrl);

        String user = "错误场景：" + (reason == null || reason.isBlank() ? "未知" : reason)
                + "\n\n以下是启动器 / 游戏日志（可能只保留末尾）：\n" + (logText == null ? "" : logText);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.trim());
        body.put("temperature", 0.2);
        List<Map<String, String>> messages = new ArrayList<>();
        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("role", "system");
        sys.put("content", SYSTEM_PROMPT);
        Map<String, String> usr = new LinkedHashMap<>();
        usr.put("role", "user");
        usr.put("content", user);
        messages.add(sys);
        messages.add(usr);
        body.put("messages", messages);

        String json = Http.MAPPER.writeValueAsString(body);
        HttpRequest req;
        try {
            req = HttpRequest.newBuilder(java.net.URI.create(endpoint))
                    .timeout(Duration.ofSeconds(90))
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Authorization", "Bearer " + apiKey.trim())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            throw new IOException("AI 接口地址无效: " + endpoint);
        }

        HttpResponse<byte[]> resp;
        try {
            resp = Http.client().send(req, HttpResponse.BodyHandlers.ofByteArray());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IOException("AI 请求超时（90 秒），请检查网络或稍后重试");
        }

        String raw = new String(resp.body(), StandardCharsets.UTF_8);
        if (resp.statusCode() != 200) {
            String detail = "";
            try {
                JsonNode j = Http.MAPPER.readTree(raw);
                detail = j.path("error").path("message").asText("");
                if (detail.isBlank()) detail = j.path("message").asText("");
            } catch (Exception ignored) {
            }
            if (detail.isBlank()) detail = raw.length() > 300 ? raw.substring(0, 300) : raw;
            String hint = switch (resp.statusCode()) {
                case 401 -> "（API 密钥无效或没有权限）";
                case 403 -> "（无权访问该模型）";
                case 404 -> "（接口地址或模型不存在）";
                case 429 -> "（请求过于频繁或额度不足）";
                default -> "";
            };
            throw new IOException("AI 接口返回 HTTP " + resp.statusCode() + hint
                    + (detail.isBlank() ? "" : ": " + detail.trim()));
        }

        JsonNode root = Http.MAPPER.readTree(raw);
        JsonNode err = root.path("error");
        if (!err.isMissingNode() && !err.isNull()) {
            String detail = err.isTextual() ? err.asText()
                    : err.path("message").asText(err.toString());
            throw new IOException("AI 接口错误: " + detail);
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IOException("AI 返回格式异常：没有 choices");
        }
        String content = choices.path(0).path("message").path("content").asText("");
        if (content.isBlank()) {
            content = choices.path(0).path("message").path("reasoning_content").asText("");
        }
        if (content.isBlank()) throw new IOException("AI 返回内容为空");
        return content.trim();
    }

    // ---------------- 错误日志收集 ----------------

    /** 收集启动器日志、游戏日志、崩溃报告的末尾内容，拼成给 AI 的文本 */
    public static String collectErrorLog(Config cfg, Path mcDir, String reason) {
        StringBuilder sb = new StringBuilder();
        sb.append("启动器版本: ").append(Constants.VERSION).append('\n');
        sb.append("系统: ").append(System.getProperty("os.name", "")).append(' ')
                .append(System.getProperty("os.version", "")).append(" / ")
                .append(System.getProperty("os.arch", "")).append('\n');
        sb.append("启动器 Java: ").append(System.getProperty("java.version", "")).append('\n');
        if (reason != null && !reason.isBlank()) {
            sb.append("错误场景: ").append(reason).append('\n');
        }

        appendSection(sb, "启动器日志 (" + Constants.LOG_FILE.getFileName() + ")",
                Constants.LOG_FILE, 7000);
        for (Path log : candidateLogs(cfg, mcDir)) {
            appendSection(sb, "游戏日志 (" + log.getFileName() + ")", log, 14000);
        }
        Path crash = newestCrashReport(cfg, mcDir);
        if (crash != null) {
            appendSection(sb, "崩溃报告 (" + crash.getFileName() + ")", crash, 12000);
        }
        return sb.toString();
    }

    /** 最近一次启动之后是否产生了新的崩溃报告（用于判断退出码为 0 的崩溃） */
    public static boolean hasRecentCrashReport(Config cfg, Path mcDir, long sinceMillis) {
        for (Path dir : crashReportDirs(cfg, mcDir)) {
            if (!Files.isDirectory(dir)) continue;
            try (var s = Files.list(dir)) {
                boolean found = s.filter(Files::isRegularFile).anyMatch(p -> {
                    try {
                        return Files.getLastModifiedTime(p).toMillis() >= sinceMillis - 2000;
                    } catch (Exception e) {
                        return false;
                    }
                });
                if (found) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private static List<Path> candidateLogs(Config cfg, Path mcDir) {
        List<Path> out = new ArrayList<>();
        if (mcDir != null) {
            out.add(mcDir.resolve("logs").resolve("launcher-latest.log"));
            out.add(mcDir.resolve("logs").resolve("latest.log"));
            String cur = cfg == null ? "" : cfg.getString("current_version");
            if (cur != null && !cur.isBlank()) {
                Path ver = mcDir.resolve("versions").resolve(cur);
                out.add(ver.resolve("game").resolve("logs").resolve("launcher-latest.log"));
                out.add(ver.resolve("game").resolve("logs").resolve("latest.log"));
            }
        }
        return existingDistinct(out);
    }

    private static List<Path> crashReportDirs(Config cfg, Path mcDir) {
        List<Path> out = new ArrayList<>();
        if (mcDir != null) {
            out.add(mcDir.resolve("crash-reports"));
            String cur = cfg == null ? "" : cfg.getString("current_version");
            if (cur != null && !cur.isBlank()) {
                Path ver = mcDir.resolve("versions").resolve(cur);
                out.add(ver.resolve("game").resolve("crash-reports"));
                out.add(ver.resolve("crash-reports"));
            }
        }
        return existingDirsDistinct(out);
    }

    private static List<Path> existingDirsDistinct(List<Path> paths) {
        List<Path> out = new ArrayList<>();
        for (Path p : paths) {
            try {
                if (p != null && Files.isDirectory(p)) {
                    Path abs = p.toAbsolutePath().normalize();
                    if (!out.contains(abs)) out.add(abs);
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static List<Path> existingDistinct(List<Path> paths) {
        List<Path> out = new ArrayList<>();
        for (Path p : paths) {
            try {
                if (p != null && Files.isRegularFile(p)) {
                    Path abs = p.toAbsolutePath().normalize();
                    if (!out.contains(abs)) out.add(abs);
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static Path newestCrashReport(Config cfg, Path mcDir) {
        Path best = null;
        long bestTime = -1;
        for (Path dir : crashReportDirs(cfg, mcDir)) {
            if (!Files.isDirectory(dir)) continue;
            try (var s = Files.list(dir)) {
                for (Path p : s.filter(Files::isRegularFile).toList()) {
                    try {
                        long t = Files.getLastModifiedTime(p).toMillis();
                        if (t > bestTime) {
                            bestTime = t;
                            best = p;
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return best;
    }

    private static void appendSection(StringBuilder sb, String title, Path file, int maxChars) {
        if (file == null || !Files.isRegularFile(file)) return;
        String tail = readTail(file, maxChars);
        if (tail == null || tail.isBlank()) return;
        sb.append("\n----- ").append(title).append(" -----\n");
        try {
            if (Files.size(file) > (long) maxChars) {
                sb.append("（日志过长，仅保留末尾约 ").append(maxChars).append(" 字符）\n");
            }
        } catch (Exception ignored) {
        }
        sb.append(tail).append('\n');
    }

    /** 读取文本文件末尾最多 maxChars 个字符；文件不存在返回空串 */
    public static String readTail(Path file, int maxChars) {
        if (file == null || !Files.isRegularFile(file) || maxChars <= 0) return "";
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            long len = raf.length();
            if (len <= 0) return "";
            long maxBytes = Math.min(len, (long) maxChars * 4);
            raf.seek(len - maxBytes);
            byte[] buf = new byte[(int) maxBytes];
            int n = raf.read(buf);
            if (n <= 0) return "";
            String s = new String(buf, 0, n, StandardCharsets.UTF_8);
            if (s.length() > maxChars) s = s.substring(s.length() - maxChars);
            return s;
        } catch (Exception e) {
            return "";
        }
    }
}
