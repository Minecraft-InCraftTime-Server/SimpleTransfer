package ict.minesunshineone.simpleTransfer.message;

import org.slf4j.Logger;

import java.util.Map;

/**
 * 控制台启动横幅
 */
public final class StartupBanner {
    private static final int INNER_WIDTH = 42;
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
        String safeVersion = (version == null || version.isBlank()) ? "unknown" : version;
        String border = "─".repeat(INNER_WIDTH);
        String blank = " ".repeat(INNER_WIDTH);
        logger.info(" ");
        logger.info("  ╭{}╮", border);
        logger.info("  │{}│", blank);
        printWord(logger, "SIMPLE");
        logger.info("  │{}│", blank);
        printWord(logger, "TRANSFER");
        logger.info("  │{}│", blank);
        logger.info("  ├{}┤", border);
        logger.info("  │{}│", center("SimpleTransfer v" + safeVersion + " · Velocity Routing"));
        logger.info("  ╰{}╯", border);
        logger.info(" ");
    }

    private static void printWord(Logger logger, String word) {
        for (int row = 0; row < 5; row++) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < word.length(); i++) {
                if (i > 0) {
                    line.append(' ');
                }
                line.append(FONT.get(word.charAt(i))[row].replace('1', '█').replace('0', ' '));
            }
            logger.info("  │{}│", center(line.toString()));
        }
    }

    private static String center(String text) {
        if (text.length() >= INNER_WIDTH) {
            return text.substring(0, INNER_WIDTH);
        }
        int left = (INNER_WIDTH - text.length()) / 2;
        return " ".repeat(left) + text + " ".repeat(INNER_WIDTH - text.length() - left);
    }
}
