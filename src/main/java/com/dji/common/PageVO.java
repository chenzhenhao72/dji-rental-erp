package com.dji.common;

import lombok.Data;
import java.util.List;

@Data
public class PageVO<T> {
    private List<T> records;
    private Long total;
    private Long current;
    private Long size;

    public static <T> PageVO<T> of(List<T> records, Long total) {
        PageVO<T> vo = new PageVO<>();
        vo.setRecords(records);
        vo.setTotal(total);
        return vo;
    }

    public static <T> PageVO<T> of(com.baomidou.mybatisplus.extension.plugins.pagination.Page<T> page) {
        PageVO<T> vo = new PageVO<>();
        vo.setRecords(page.getRecords());
        vo.setTotal(page.getTotal());
        vo.setCurrent(page.getCurrent());
        vo.setSize(page.getSize());
        return vo;
    }

    public static <T> PageVO<T> of(List<T> records, Number total) {
        PageVO<T> vo = new PageVO<>();
        vo.setRecords(records);
        vo.setTotal(total != null ? total.longValue() : 0L);
        return vo;
    }

    public static <T> PageVO<T> of(List<T> records, Number total, Number current, Number size) {
        PageVO<T> vo = new PageVO<>();
        vo.setRecords(records);
        vo.setTotal(total != null ? total.longValue() : 0L);
        vo.setCurrent(current != null ? current.longValue() : 1L);
        vo.setSize(size != null ? size.longValue() : 10L);
        return vo;
    }
}