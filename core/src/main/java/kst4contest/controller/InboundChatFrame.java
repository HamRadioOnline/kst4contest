package kst4contest.controller;

/**
 * The fields of an ON4KST chat frame ({@code CH} live, {@code CR} history), as split on
 * {@code |}: normally {@code opcode|category|epoch|senderCall|senderName|0|text|receiver|}.
 *
 * <p>Read exactly as the frame branches always did: no trimming and no validation, so a
 * short frame fails where it failed before.</p>
 */
record InboundChatFrame(
        String categoryNumber,
        String epoch,
        String senderCall,
        String senderName,
        String text,
        String receiverField) {

    /** Personal sysop notices repeat ON4KST in field 7 and address the full login in field 5. */
    static boolean isPersonalSysopNotice(String[] fields, String loginCall) {
        return fields.length >= 8
                && "ON4KST".equalsIgnoreCase(fields[3])
                && "sysop".equalsIgnoreCase(fields[4])
                && "ON4KST".equalsIgnoreCase(fields[7])
                && !fields[5].isBlank()
                && !"0".equals(fields[5])
                && fields[5].equalsIgnoreCase(loginCall);
    }

    static InboundChatFrame of(String[] fields) {
        return new InboundChatFrame(fields[1], fields[2], fields[3], fields[4], fields[6], fields[7]);
    }
}
