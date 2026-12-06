package ict.minesunshineone.simpleTransfer.message;

import org.slf4j.Logger;

import java.util.Map;

/**
 * 控制台启动横幅
 */
public final class StartupBanner {
    private static final int BANNER_INNER_WIDTH = 42;
    private static final Map<Character, String[]> FONT = Map.ofEntries(
            Map.entry('S', new String[] {"111", "100", "111", "001", "111"}),
            Map.entry('I', new String[] {"111", "010", "010", "010", "111"}),
            Map.entry('M', new String[] {"10001", "11011", "10101", "10001", "10001"}),
            Map.entry('P', new String[] {"110", "101", "110", "100", "100"}),
            Map.entry('L', new String[] {"100", "100", "100", "100", "111"}),
            Map.entry('E', new String[] {"111", "100", "110", "100", "111"}),
            Map.entry('T', new String[] {"111", "010", "010", "010", "010"}),
            Map.entry('R', new String[] {"110", "101", "110", "101", "101"}),
            Map.entry('A', new String[] {"010", "101", "111", "101", "101"}),
            Map.entry('N', new String[] {"10001", "11001", "10101", "10011", "10001"}),
            Map.entry('F', new String[] {"111", "100", "110", "100", "100"}));

    private StartupBanner() {
    }

    public static void show(Logger logger, String version) {
        if (logger == null) {
            return;
        }
        String safeVersion = (version == null || version.isBlank()) ? "unknown" : version;
        String border = "─".repeat(BANNER_INNER_WIDTH);
        logger.info(" ");
        logger.info("  ╭{}╮", border);
        logger.info("  │{}│", " ".repeat(BANNER_INNER_WIDTH));
        printWord(logger, "SIMPLE");
        logger.info("  │{}│", " ".repeat(BANNER_INNER_WIDTH));
        printWord(logger, "TRANSFER");
        logger.info("  │{}│", " ".repeat(BANNER_INNER_WIDTH));
        logger.info("  ├{}┤", border);
        String subtitle = "SimpleTransfer v" + safeVersion + " · Velocity Routing";
        logger.info("  │{}│", center(subtitle, BANNER_INNER_WIDTH));
        logger.info("  ╰{}╯", border);
        logger.info(" ");
    }

    private static void printWord(Logger logger, String word) {
        for (int rowIndex = 0; rowIndex < 5; rowIndex++) {
            StringBuilder line = new StringBuilder();
            for (int charIndex = 0; charIndex < word.length(); charIndex++) {
                if (charIndex > 0) {
                    line.append(' ');
                }
                String[] glyph = FONT.get(word.charAt(charIndex));
                if (glyph != null) {
                    line.append(glyph[rowIndex].replace('1', '█').replace('0', ' '));
                }
            }
            logger.info("  │{}│", center(line.toString(), BANNER_INNER_WIDTH));
        }
    }

    private static String center(String text, int width) {
        if (text.length() >= width) {
            return text.substring(0, width);
        }
        int left = (width - text.length()) / 2;
        int right = width - text.length() - left;
        return " ".repeat(left) + text + " ".repeat(right);
    }
}
