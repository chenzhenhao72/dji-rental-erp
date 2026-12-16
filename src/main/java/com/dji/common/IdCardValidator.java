package com.dji.common;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * 18位居民身份证号校验（GB 11643-1999）：格式 + 出生日期真实性 + 末位校验码。
 *
 * <p>只做格式层面的合法性校验，不代表这个号码真的存在或本人在操作——
 * 身份证免押是运营人工核验证件后录入，校验只是防止手滑输错位数/校验码。</p>
 */
public final class IdCardValidator {

    private static final Pattern SHAPE = Pattern.compile("^\\d{17}[0-9X]$");
    /** 前17位各自的加权因子，GB 11643-1999 附录 */
    private static final int[] WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    /** sum % 11 的结果对应的校验码，索引即余数 */
    private static final char[] CHECK_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
    private static final DateTimeFormatter BIRTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private IdCardValidator() {
    }

    /** 去首尾空白、末位统一转大写（x → X），方便后续比较和入库格式统一 */
    public static String normalize(String idCardNo) {
        if (idCardNo == null) return null;
        String trimmed = idCardNo.trim();
        return trimmed.isEmpty() ? trimmed : trimmed.toUpperCase();
    }

    /** 传入前请先 {@link #normalize}，这里只管校验，不做归一化 */
    public static boolean isValid(String idCardNo) {
        if (idCardNo == null || !SHAPE.matcher(idCardNo).matches()) return false;
        if (!isValidBirthDate(idCardNo)) return false;
        return computeCheckCode(idCardNo) == idCardNo.charAt(17);
    }

    private static boolean isValidBirthDate(String idCardNo) {
        try {
            LocalDate birth = LocalDate.parse(idCardNo.substring(6, 14), BIRTH_FORMAT);
            return birth.getYear() >= 1900 && !birth.isAfter(LocalDate.now());
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static char computeCheckCode(String idCardNo) {
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (idCardNo.charAt(i) - '0') * WEIGHTS[i];
        }
        return CHECK_CODES[sum % 11];
    }
}
