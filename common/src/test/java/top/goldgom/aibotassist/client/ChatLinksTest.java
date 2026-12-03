package top.goldgom.aibotassist.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatLinksTest {
    @Test
    void parsesMarkdownLinksBalancedParenthesesAndUnicodeWikiPaths() {
        List<ChatLinks.Span> spans = ChatLinks.tokenize(
            "参考 [红石电路维基](https://zh.minecraft.wiki/w/红石_(消歧义)) 与 [NeoForge 文档](https://docs.neoforged.net/)。");
        List<ChatLinks.Span> links = spans.stream().filter(s -> s.kind() == ChatLinks.Kind.LINK).toList();
        assertEquals(2, links.size());
        assertEquals("红石电路维基", links.get(0).text());
        assertTrue(links.get(0).url().startsWith("https://zh.minecraft.wiki/w/"));
        assertTrue(links.get(0).url().endsWith("_(%E6%B6%88%E6%AD%A7%E4%B9%89)"));
        assertEquals("NeoForge 文档", links.get(1).text());
        assertEquals("https://docs.neoforged.net/", links.get(1).url());
    }

    @Test
    void parsesBareUrlsStripsTrailingPunctuationAndGluedChineseProse() {
        List<ChatLinks.Span> spans = ChatLinks.tokenize(
            "请访问https://openai.goldgom.top/v1获取密钥（或查看 https://example.com/docs?tab=api, 以及 `https://opencode.ai/zen`）。");
        List<ChatLinks.Span> links = spans.stream().filter(s -> s.kind() == ChatLinks.Kind.LINK).toList();
        assertEquals(3, links.size());
        assertEquals("https://openai.goldgom.top/v1", links.get(0).url());
        assertEquals("https://example.com/docs?tab=api", links.get(1).url());
        assertEquals("https://opencode.ai/zen", links.get(2).url());

        // Balanced parens inside bare URL must be preserved while outer paren is stripped
        List<ChatLinks.Span> wiki = ChatLinks.tokenize("(详见 https://en.wikipedia.org/wiki/Redstone_(Minecraft))");
        List<ChatLinks.Span> wikiLinks = wiki.stream().filter(s -> s.kind() == ChatLinks.Kind.LINK).toList();
        assertEquals(1, wikiLinks.size());
        assertEquals("https://en.wikipedia.org/wiki/Redstone_(Minecraft)", wikiLinks.get(0).url());
    }

    @Test
    void rejectsNonHttpSchemesEmbeddedCredentialsAndMalformedUrls() {
        assertNull(ChatLinks.sanitizeHttpUrl("javascript:alert(1)"));
        assertNull(ChatLinks.sanitizeHttpUrl("file:///C:/Windows/System32/cmd.exe"));
        assertNull(ChatLinks.sanitizeHttpUrl("data:text/html,<script>alert(1)</script>"));
        assertNull(ChatLinks.sanitizeHttpUrl("https://trusted.example@evil.example/login"));
        assertNull(ChatLinks.sanitizeHttpUrl("https://"));

        List<ChatLinks.Span> unsafe = ChatLinks.tokenize("危险链接 [点我](javascript:alert(1)) 与 [本地](file:///etc/passwd)");
        assertTrue(unsafe.stream().noneMatch(s -> s.kind() == ChatLinks.Kind.LINK));
    }
}
