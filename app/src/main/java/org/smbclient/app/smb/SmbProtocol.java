package org.smbclient.app.smb;

/**
 * SMB 协议选择与回退策略。
 *
 * 历史实现只依赖 pysmb（仅 SMB1）。v2.4 起 SMB2/2.1/3.x 由 smbj 提供，
 * SMB1 仍由 pysmb 提供，因此需要一处集中的选择逻辑：
 *
 * - "SMB2"：只走 SMB2/3，不降级（用户明确要求）
 * - "SMB1"：只走 pysmb
 * - "自动"：先试 SMB2/3，失败再试 SMB1，兼顾新旧服务器
 */
public final class SmbProtocol {

    public static final String AUTO = "自动";
    public static final String SMB2 = "SMB2";
    public static final String SMB1 = "SMB1";

    /** 下拉框展示文案，顺序与 valueAt 一致。 */
    public static final String[] LABELS = {
            "自动（推荐）",
            "SMB2 / SMB3",
            "SMB1（旧设备）"
    };

    private SmbProtocol() {
    }

    /** 把下拉框位置转成持久化取值。 */
    public static String valueAt(int position) {
        switch (position) {
            case 1:
                return SMB2;
            case 2:
                return SMB1;
            default:
                return AUTO;
        }
    }

    /** 把持久化取值转成下拉框位置。 */
    public static int positionOf(String value) {
        if (SMB2.equals(value)) {
            return 1;
        }
        if (SMB1.equals(value)) {
            return 2;
        }
        return 0;
    }

    /** 是否先尝试 SMB2/3（自动与显式 SMB2）。 */
    public static boolean preferSmb2(String value) {
        return SMB2.equals(value) || AUTO.equals(value);
    }

    /** SMB2 失败后是否允许回退到 SMB1（仅自动模式）。 */
    public static boolean allowSmb1Fallback(String value) {
        return AUTO.equals(value);
    }

    /** 是否只需走 SMB1（显式 SMB1）。 */
    public static boolean forceSmb1(String value) {
        return SMB1.equals(value);
    }
}
