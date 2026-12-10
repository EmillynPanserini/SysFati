package br.com.sysfati.infrastructure.excel;

import org.junit.jupiter.api.Test;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PlanilhaExcelTest {
    @Test
    void preservaNumerosDatasCodigosETextoSemExecutarFormulas() throws Exception {
        var dia = LocalDate.of(2027, 1, 15);
        var encoded = PlanilhaExcel.escrever("Teste", List.of(List.of(
                new BigDecimal("10.25"), new BigDecimal("-124.00"), dia, "001.01", "=1+1")));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            var row = workbook.getSheetAt(0).getRow(0);
            assertThat(row.getCell(0).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(BigDecimal.valueOf(row.getCell(0).getNumericCellValue())).isEqualByComparingTo("10.25");
            assertThat(BigDecimal.valueOf(row.getCell(1).getNumericCellValue())).isEqualByComparingTo("-124");
            assertThat(DateUtil.isCellDateFormatted(row.getCell(2))).isTrue();
            assertThat(row.getCell(2).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(dia);
            assertThat(row.getCell(3).getStringCellValue()).isEqualTo("001.01");
            assertThat(row.getCell(4).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(4).getStringCellValue()).isEqualTo("=1+1");
        }
    }

    @Test
    void identificaValoresExtremosSemArredondamentoSilencioso() throws Exception {
        var extremo = new BigDecimal("99999999999999999.99");
        var encoded = PlanilhaExcel.escrever("Teste", List.of(List.of(extremo, new BigDecimal("9999999999999.99"))));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            var row = workbook.getSheetAt(0).getRow(0);
            assertThat(row.getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(0).getStringCellValue()).isEqualTo(extremo.toPlainString());
            assertThat(row.getCell(0).getCellComment().getString().getString()).contains("exato", "precisão");
            assertThat(row.getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(BigDecimal.valueOf(row.getCell(1).getNumericCellValue())).isEqualByComparingTo("9999999999999.99");
        }
    }
}
