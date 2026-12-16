package com.dji.service.sf;

import com.dji.common.dto.sf.SfAddressDTO;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SfAddressParser {
    private static final Pattern PROVINCE = Pattern.compile(
            "^(北京市|上海市|天津市|重庆市|[^省]+省|[^自治区]+自治区|内蒙古自治区|广西壮族自治区|西藏自治区|宁夏回族自治区|新疆维吾尔自治区)");
    private static final Pattern CITY = Pattern.compile("^([^市]+市|[^州]+自治州|[^地区]+地区|[^盟]+盟)");
    private static final Pattern DISTRICT = Pattern.compile("^([^区县旗]+[区县旗])");

    private SfAddressParser() {}

    public static SfAddressDTO parse(String raw) {
        SfAddressDTO result = new SfAddressDTO();
        String input = raw == null ? "" : raw.trim().replaceAll("\\s+", "");
        if (input.isEmpty()) {
            result.setAddress("");
            return result;
        }

        Matcher provinceMatcher = PROVINCE.matcher(input);
        if (!provinceMatcher.find()) {
            result.setAddress(input);
            return result;
        }
        String province = provinceMatcher.group(1);
        String remaining = input.substring(province.length());
        String city;
        if (isMunicipality(province)) {
            city = province;
            if (remaining.startsWith(province)) remaining = remaining.substring(province.length());
        } else {
            Matcher cityMatcher = CITY.matcher(remaining);
            if (!cityMatcher.find()) {
                result.setProvince(province);
                result.setAddress(remaining);
                return result;
            }
            city = cityMatcher.group(1);
            remaining = remaining.substring(city.length());
        }

        Matcher districtMatcher = DISTRICT.matcher(remaining);
        if (!districtMatcher.find()) {
            result.setProvince(province);
            result.setCity(city);
            result.setAddress(remaining);
            return result;
        }
        String district = districtMatcher.group(1);
        remaining = remaining.substring(district.length());

        String repeatedPrefix = province + city + district;
        while (remaining.startsWith(repeatedPrefix)) {
            remaining = remaining.substring(repeatedPrefix.length());
        }

        result.setProvince(province);
        result.setCity(city);
        result.setDistrict(district);
        result.setAddress(remaining);
        return result;
    }

    private static boolean isMunicipality(String province) {
        return "北京市".equals(province) || "上海市".equals(province)
                || "天津市".equals(province) || "重庆市".equals(province);
    }
}
