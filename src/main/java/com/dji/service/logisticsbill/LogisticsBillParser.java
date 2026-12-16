package com.dji.service.logisticsbill;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/** 解析顺丰官方消费账单。表头按名称定位，绝不依赖固定行号。 */
@Component
public class LogisticsBillParser {
    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final Set<String> REQUIRED = new LinkedHashSet<>(Arrays.asList(
            "运单号", "交易时间", "交易类型", "支付方式", "消费总金额"));
    private static final Pattern WAYBILL = Pattern.compile("^[A-Z0-9]{10,32}$");
    private static final DateTimeFormatter OUTPUT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<DateTimeFormatter> DATE_TIME_FORMATS = Arrays.asList(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ParsedBill parse(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("请选择账单文件");
        if (file.getSize() > MAX_FILE_SIZE) throw new IllegalArgumentException("账单文件不能超过10MB");
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try {
            byte[] bytes = file.getBytes();
            List<List<CellValue>> grid;
            if (name.endsWith(".xlsx")) grid = readWorkbook(bytes);
            else if (name.endsWith(".csv")) grid = readCsv(bytes);
            else throw new IllegalArgumentException("仅支持顺丰官方xlsx或csv账单");
            ParsedBill parsed = parseGrid(grid);
            parsed.setFileSha256(sha256(bytes));
            return parsed;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("账单文件解析失败：" + e.getMessage(), e);
        }
    }

    private List<List<CellValue>> readWorkbook(byte[] bytes) throws Exception {
        List<List<CellValue>> grid = new ArrayList<>();
        DataFormatter formatter = new DataFormatter(Locale.CHINA);
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() == 0) throw new IllegalArgumentException("账单中没有工作表");
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                List<CellValue> values = new ArrayList<>();
                int last = Math.max(0, row.getLastCellNum());
                for (int i = 0; i < last; i++) {
                    Cell cell = row.getCell(i, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    if (cell == null) values.add(new CellValue("", false));
                    else if (cell.getCellType() == CellType.FORMULA) values.add(new CellValue("", true));
                    else if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                        LocalDateTime date = cell.getLocalDateTimeCellValue();
                        values.add(new CellValue(date.format(OUTPUT_TIME), false));
                    } else values.add(new CellValue(formatter.formatCellValue(cell).trim(), false));
                }
                grid.add(values);
            }
        }
        return grid;
    }

    private List<List<CellValue>> readCsv(byte[] bytes) throws Exception {
        Charset charset = detectCharset(bytes);
        String text = new String(bytes, charset);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<List<CellValue>> grid = new ArrayList<>();
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(text.getBytes(charset)), charset);
             CSVParser parser = CSVFormat.DEFAULT.parse(reader)) {
            for (CSVRecord record : parser) {
                List<CellValue> row = new ArrayList<>();
                for (String value : record) row.add(new CellValue(value == null ? "" : value.trim(), false));
                grid.add(row);
            }
        }
        return grid;
    }

    private ParsedBill parseGrid(List<List<CellValue>> grid) {
        int headerIndex = findHeader(grid);
        if (headerIndex < 0) throw new IllegalArgumentException("未找到顺丰账单标准表头");
        Map<String, Integer> columns = columns(grid.get(headerIndex));
        for (String required : REQUIRED) {
            if (!columns.containsKey(required)) throw new IllegalArgumentException("账单缺少字段：" + required);
        }
        ParsedBill result = new ParsedBill();
        result.setRows(new ArrayList<>());
        LocalDate min = null;
        LocalDate max = null;
        for (int rowIndex = headerIndex + 1; rowIndex < grid.size(); rowIndex++) {
            List<CellValue> cells = grid.get(rowIndex);
            if (isBlank(cells)) continue;
            for (String required : REQUIRED) {
                CellValue cell = cell(cells, columns.get(required));
                if (cell.formula) throw new IllegalArgumentException("第" + (rowIndex + 1) + "行字段“" + required + "”包含公式，已停止导入");
            }
            ParsedRow row = parseRow(cells, columns, rowIndex + 1);
            result.getRows().add(row);
            if (row.getTransactionTime() != null) {
                LocalDate date = row.getTransactionTime().toLocalDate();
                min = min == null || date.isBefore(min) ? date : min;
                max = max == null || date.isAfter(max) ? date : max;
            }
        }
        if (result.getRows().isEmpty()) throw new IllegalArgumentException("账单中没有明细数据");
        result.setStatementStartDate(min);
        result.setStatementEndDate(max);
        return result;
    }

    private ParsedRow parseRow(List<CellValue> cells, Map<String, Integer> columns, int sourceRowNo) {
        ParsedRow row = new ParsedRow();
        row.setSourceRowNo(sourceRowNo);
        row.setWaybillNo(normalizeWaybill(value(cells, columns, "运单号")));
        row.setTransactionType(value(cells, columns, "交易类型"));
        row.setPaymentMethod(value(cells, columns, "支付方式"));
        row.setProductType(value(cells, columns, "产品类型"));
        row.setCardSuffix(cardSuffix(firstNonBlank(value(cells, columns, "主卡号"), value(cells, columns, "副卡号"))));
        try {
            row.setTransactionTime(parseTime(value(cells, columns, "交易时间")));
            row.setTotalAmount(parseMoney(value(cells, columns, "消费总金额"), true));
            row.setPrincipalAmount(parseMoney(value(cells, columns, "消费本金"), false));
            row.setGiftAmount(parseMoney(value(cells, columns, "消费赠送金"), false));
            row.setBilledWeight(parseMoney(value(cells, columns, "计费总重量（KG）"), false));
            if (!WAYBILL.matcher(row.getWaybillNo()).matches()) mark(row, "MANUAL_REVIEW", "INVALID_WAYBILL", "运单号格式异常");
            else if (!"消费".equals(row.getTransactionType())) mark(row, "EXCLUDED", "UNSUPPORTED_TRANSACTION_TYPE", "仅处理消费记录");
            else if (!"寄付".equals(row.getPaymentMethod())) mark(row, "EXCLUDED", "NOT_SENDER_PAID", "仅处理寄付记录");
            else if (row.getTotalAmount() == null || row.getTotalAmount().compareTo(BigDecimal.ZERO) <= 0)
                mark(row, "MANUAL_REVIEW", "INVALID_AMOUNT", "消费总金额必须大于0");
            else if (row.getTotalAmount().scale() > 2)
                mark(row, "MANUAL_REVIEW", "INVALID_AMOUNT_SCALE", "消费总金额最多保留两位小数");
            else mark(row, "ELIGIBLE", null, null);
        } catch (RuntimeException e) {
            mark(row, "MANUAL_REVIEW", "INVALID_ROW", e.getMessage());
        }
        row.setPayloadJson(safePayload(row));
        return row;
    }

    private String safePayload(ParsedRow row) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("waybillNo", row.getWaybillNo());
        payload.put("transactionTime", row.getTransactionTime() == null ? null : row.getTransactionTime().format(OUTPUT_TIME));
        payload.put("transactionType", row.getTransactionType());
        payload.put("paymentMethod", row.getPaymentMethod());
        payload.put("totalAmount", row.getTotalAmount());
        payload.put("principalAmount", row.getPrincipalAmount());
        payload.put("giftAmount", row.getGiftAmount());
        payload.put("cardSuffix", row.getCardSuffix());
        payload.put("productType", row.getProductType());
        payload.put("billedWeight", row.getBilledWeight());
        payload.put("sourceRowNo", row.getSourceRowNo());
        try { return objectMapper.writeValueAsString(payload); }
        catch (Exception e) { throw new IllegalStateException("账单摘要生成失败", e); }
    }

    private static int findHeader(List<List<CellValue>> grid) {
        for (int i = 0; i < Math.min(grid.size(), 100); i++) {
            if (columns(grid.get(i)).keySet().containsAll(REQUIRED)) return i;
        }
        return -1;
    }

    private static Map<String, Integer> columns(List<CellValue> cells) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            String header = normalizeHeader(cells.get(i).value);
            if (!header.isEmpty()) result.put(header, i);
        }
        return result;
    }

    private static String normalizeHeader(String value) {
        return value == null ? "" : value.replace("\uFEFF", "").replaceAll("\\s+", "").trim();
    }

    private static boolean isBlank(List<CellValue> cells) {
        for (CellValue cell : cells) if (cell != null && !cell.value.trim().isEmpty()) return false;
        return true;
    }

    private static CellValue cell(List<CellValue> cells, Integer index) {
        return index == null || index < 0 || index >= cells.size() ? new CellValue("", false) : cells.get(index);
    }

    private static String value(List<CellValue> cells, Map<String, Integer> columns, String name) {
        return cell(cells, columns.get(name)).value.trim();
    }

    private static LocalDateTime parseTime(String value) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("交易时间不能为空");
        for (DateTimeFormatter formatter : DATE_TIME_FORMATS) {
            try { return LocalDateTime.parse(value.trim(), formatter); }
            catch (DateTimeParseException ignored) { }
        }
        throw new IllegalArgumentException("交易时间格式异常");
    }

    private static BigDecimal parseMoney(String value, boolean required) {
        if (value == null || value.trim().isEmpty()) {
            if (required) throw new IllegalArgumentException("消费总金额不能为空");
            return null;
        }
        try { return new BigDecimal(value.replace(",", "").replace("¥", "").trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("金额格式异常"); }
    }

    private static String normalizeWaybill(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static String cardSuffix(String value) {
        if (value == null) return null;
        String normalized = value.replaceAll("\\s+", "");
        return normalized.isEmpty() ? null : normalized.substring(Math.max(0, normalized.length() - 4));
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.trim().isEmpty() ? first : second;
    }

    private static void mark(ParsedRow row, String status, String reasonCode, String reasonMessage) {
        row.setParseStatus(status);
        row.setReasonCode(reasonCode);
        row.setReasonMessage(reasonMessage);
    }

    private static Charset detectCharset(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return StandardCharsets.UTF_8;
        } catch (CharacterCodingException ignored) {
            return Charset.forName("GB18030");
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest) result.append(String.format("%02x", value));
            return result.toString();
        } catch (Exception e) { throw new IllegalStateException("SHA-256计算失败", e); }
    }

    private static final class CellValue {
        private final String value;
        private final boolean formula;
        private CellValue(String value, boolean formula) { this.value = value == null ? "" : value; this.formula = formula; }
    }

    @Data
    public static class ParsedBill {
        private String fileSha256;
        private LocalDate statementStartDate;
        private LocalDate statementEndDate;
        private List<ParsedRow> rows;
    }

    @Data
    public static class ParsedRow {
        private Integer sourceRowNo;
        private String waybillNo;
        private LocalDateTime transactionTime;
        private String transactionType;
        private String paymentMethod;
        private BigDecimal totalAmount;
        private BigDecimal principalAmount;
        private BigDecimal giftAmount;
        private String cardSuffix;
        private String productType;
        private BigDecimal billedWeight;
        private String parseStatus;
        private String reasonCode;
        private String reasonMessage;
        private String payloadJson;
    }
}
