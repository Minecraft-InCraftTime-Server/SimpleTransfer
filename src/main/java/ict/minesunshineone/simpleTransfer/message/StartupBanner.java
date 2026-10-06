package ict.minesunshineone.simpleTransfer.message;

import org.slf4j.Logger;

import java.util.Map;

public final class StartupBanner {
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
        logger.info(" ");
        printWord(logger, "SIMPLE");
        logger.info(" ");
        printWord(logger, "TRANSFER");
        logger.info(" ");
        logger.info(" SimpleTransfer v{} · Smart transfer routing", version);
    }

    private static void printWord(Logger logger, String word) {
        for (int rowIndex = 0; rowIndex < 5; rowIndex++) {
            StringBuilder line = new StringBuilder();
            for (int characterIndex = 0; characterIndex < word.length(); characterIndex++) {
                if (characterIndex > 0) {
                    line.append(' ');
                }
                line.append(FONT.get(word.charAt(characterIndex))[rowIndex].replace('1', '█').replace('0', ' '));
            }
            logger.info(" {}{}", " ".repeat(Math.max(0, (33 - line.length()) / 2)), line);
        }
    }
}
