package com.easyiot.common;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.function.Function;

/**
 * 分页响应: { records, total, page, size }
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PageVO<T> {

    private List<T> records;
    private long total;
    private long page;
    private long size;

    public static <E, T> PageVO<T> of(Page<E> p, Function<E, T> converter) {
        List<T> records = p.getRecords().stream().map(converter).toList();
        return new PageVO<>(records, p.getTotal(), p.getCurrent(), p.getSize());
    }
}
