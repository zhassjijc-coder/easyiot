package com.easyiot.common;

/** 写接口与分页的基础输入约束，错误在访问数据库前返回。 */
public final class RequestValidation {
    private RequestValidation() { }

    public static String requiredText(String value, String label, int maxLength) {
        if (value == null || value.isBlank() || value.strip().length() > maxLength) {
            throw new BizException(label + "不能为空且不能超过 " + maxLength + " 个字符");
        }
        return value.strip();
    }

    public static String optionalText(String value, String label, int maxLength) {
        if (value != null && value.length() > maxLength) {
            throw new BizException(label + "不能超过 " + maxLength + " 个字符");
        }
        return value;
    }

    public static void page(long page, long size) {
        if (page < 1 || size < 1 || size > 500) {
            throw new BizException("page 必须为正整数，size 必须为 1 到 500");
        }
    }
}
