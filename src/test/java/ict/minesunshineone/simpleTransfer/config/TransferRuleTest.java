package ict.minesunshineone.simpleTransfer.config;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransferRuleTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(TransferRuleTest.class);

    private TransferRule rule(boolean enabled, Map<String, Object> conditions, Map<String, Object> action) {
        return new TransferRule(enabled, "test-rule", conditions, action, LOGGER, false);
    }

    @Test
    void disabledRuleAndNullContextNeverMatch() {
        TransferRule disabled = rule(false, Map.of("country", "中国"), Map.of("transfer", "bgp"));
        TransferRule enabled = rule(true, Map.of("country", "中国"), Map.of("transfer", "bgp"));
        TransferRule.PlayerContext ctx = new TransferRule.PlayerContext(
                "中国", "广东", "电信", false, UUID.randomUUID(), "play.example.com", 25565);

        assertFalse(disabled.isEnabled());
        assertFalse(disabled.matches(ctx));
        assertFalse(enabled.matches(null));
    }

    @Test
    void matchesSingleAndCombinedConditions() {
        TransferRule rule = rule(true,
                Map.of("country", "中国", "province", "江苏", "isp", "电信", "has_history", false),
                Map.of("transfer", "dx"));

        UUID id = UUID.randomUUID();
        assertTrue(rule.matches(new TransferRule.PlayerContext("中国", "江苏", "电信", false, id, "play.example.com")));
        assertFalse(rule.matches(new TransferRule.PlayerContext("中国", "广东", "电信", false, id, "play.example.com")));
        assertFalse(rule.matches(new TransferRule.PlayerContext("中国", "江苏", "联通", false, id, "play.example.com")));
        assertFalse(rule.matches(new TransferRule.PlayerContext("中国", "江苏", "电信", true, id, "play.example.com")));
    }

    @Test
    void matchesPipeMultiValueAndNegation() {
        TransferRule multi = rule(true, Map.of("isp", "电信|联通"), Map.of("transfer", "dx"));
        UUID id = UUID.randomUUID();
        assertTrue(multi.matches(new TransferRule.PlayerContext("中国", "北京", "电信", false, id, "a.com")));
        assertTrue(multi.matches(new TransferRule.PlayerContext("中国", "北京", "联通", false, id, "a.com")));
        assertFalse(multi.matches(new TransferRule.PlayerContext("中国", "北京", "移动", false, id, "a.com")));

        TransferRule negated = rule(true, Map.of("country", "!中国"), Map.of("transfer", "hy"));
        assertTrue(negated.matches(new TransferRule.PlayerContext("日本", "东京", "海外", false, id, "a.com")));
        assertFalse(negated.matches(new TransferRule.PlayerContext("中国", "广东", "电信", false, id, "a.com")));
        assertFalse(negated.matches(new TransferRule.PlayerContext(null, null, null, false, id, "a.com")));

        TransferRule negatedMulti = rule(true, Map.of("province", "!北京|上海|广东"), Map.of("transfer", "bgp"));
        assertTrue(negatedMulti.matches(new TransferRule.PlayerContext("中国", "四川", "电信", false, id, "a.com")));
        assertFalse(negatedMulti.matches(new TransferRule.PlayerContext("中国", "上海", "电信", false, id, "a.com")));
    }

    @Test
    void matchesHostnameDefaultExplicitPortsWhitespaceTrailingDotAndIpv6() {
        UUID id = UUID.randomUUID();

        TransferRule defaultPortRule = rule(true, Map.of("hostname", "Play.Example.Com."), Map.of("transfer", "bgp"));
        assertTrue(defaultPortRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "play.example.com", 25565)));
        assertTrue(defaultPortRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "PLAY.EXAMPLE.COM.", 25565)));
        assertFalse(defaultPortRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "play.example.com", 25566)));

        // Spaces around '|' trimmed BEFORE default port matching
        TransferRule spacedMulti = rule(true, Map.of("hostname", " cn.example.com | tw.example.com:25566 "), Map.of("transfer", "hy"));
        assertTrue(spacedMulti.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "cn.example.com", 25565)));
        assertTrue(spacedMulti.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "tw.example.com.", 25566)));
        assertFalse(spacedMulti.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "us.example.com", 25565)));

        // Bracketed IPv6 host
        TransferRule ipv6Rule = rule(true, Map.of("hostname", "[2001:db8::1]:25566"), Map.of("transfer", "dx"));
        assertTrue(ipv6Rule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "2001:db8::1", 25566)));
        assertFalse(ipv6Rule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "2001:db8::1", 25565)));

        TransferRule negatedHostRule = rule(true, Map.of("hostname", "!main.example.com"), Map.of("reject", "wrong host"));
        assertTrue(negatedHostRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "other.example.com", 25565)));
        assertFalse(negatedHostRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, "main.example.com.", 25565)));
        assertFalse(negatedHostRule.matches(new TransferRule.PlayerContext("中国", null, null, false, id, null, 25565)));
    }

    @Test
    void matchesUuidListCaseInsensitivelyAndDefensivelyCopiesList() {
        UUID u1 = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        UUID u2 = UUID.fromString("987fcdeb-51a2-43d7-b123-456789abcdef");
        UUID other = UUID.randomUUID();

        List<String> mutable = new ArrayList<>(List.of(u1.toString().toUpperCase(), " " + u2 + " "));
        TransferRule listRule = rule(true, Map.of("uuid", mutable), Map.of("transfer", "vip"));
        mutable.clear(); // Mutating original list must not affect compiled rule

        assertTrue(listRule.matches(new TransferRule.PlayerContext(null, null, null, false, u1, "a.com")));
        assertTrue(listRule.matches(new TransferRule.PlayerContext(null, null, null, false, u2, "a.com")));
        assertFalse(listRule.matches(new TransferRule.PlayerContext(null, null, null, false, other, "a.com")));
        assertFalse(listRule.matches(new TransferRule.PlayerContext(null, null, null, false, null, "a.com")));

        TransferRule pipeRule = rule(true, Map.of("uuid", u1.toString().toUpperCase() + "|" + u2), Map.of("transfer", "vip"));
        assertTrue(pipeRule.matches(new TransferRule.PlayerContext(null, null, null, false, u1, "a.com")));
        assertTrue(pipeRule.matches(new TransferRule.PlayerContext(null, null, null, false, u2, "a.com")));
        assertFalse(pipeRule.matches(new TransferRule.PlayerContext(null, null, null, false, other, "a.com")));
    }

    @Test
    void unknownConditionDoesNotMatch() {
        TransferRule rule = rule(true, Map.of("unknown_key", "value"), Map.of("transfer", "bgp"));
        assertFalse(rule.matches(new TransferRule.PlayerContext("中国", "广东", "电信", false, UUID.randomUUID(), "a.com")));
    }

    @Test
    void executeActionSupportsTransferSkipAndReject() {
        TransferRule transferRule = rule(true, Map.of("country", "中国"), Map.of("transfer", "bgp"));
        assertEquals("bgp", transferRule.executeAction());
        assertNull(transferRule.getRejectReason());

        TransferRule skipRule = rule(true, Map.of("country", "中国"), Map.of("skip", true));
        assertNull(skipRule.executeAction());
        assertNull(skipRule.getRejectReason());

        TransferRule rejectRule = rule(true, Map.of("country", "中国"), Map.of("reject", "请使用主域名"));
        assertEquals("REJECT", rejectRule.executeAction());
        assertEquals("请使用主域名", rejectRule.getRejectReason());
    }
}
