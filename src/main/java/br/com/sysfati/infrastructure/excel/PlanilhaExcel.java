package br.com.sysfati.infrastructure.excel;

import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.*;
import java.util.*;
import java.math.BigDecimal;
import java.time.LocalDate;

public final class PlanilhaExcel {
    private PlanilhaExcel() {}

    public static String escrever(String nome, List<? extends List<?>> linhas) {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet(nome);
            var money = workbook.createCellStyle();
            money.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00;[Red]-#,##0.00"));
            var date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            var drawing = sheet.createDrawingPatriarch();
            for (int i = 0; i < linhas.size(); i++) {
                var row = sheet.createRow(i);
                for (int j = 0; j < linhas.get(i).size(); j++) {
                    var value = linhas.get(i).get(j);
                    var cell = row.createCell(j, CellType.STRING);
                    if (value instanceof BigDecimal decimal) {
                        // Conversão somente na serialização; todos os cálculos permanecem decimais.
                        double numeric = decimal.doubleValue();
                        if (decimal.stripTrailingZeros().precision() <= 15 && Double.isFinite(numeric)
                                && BigDecimal.valueOf(numeric).compareTo(decimal) == 0) {
                            cell.setCellValue(numeric);
                            cell.setCellStyle(money);
                        } else {
                            cell.setCellValue(decimal.toPlainString());
                            var anchor = workbook.getCreationHelper().createClientAnchor();
                            anchor.setCol1(j); anchor.setCol2(j + 3); anchor.setRow1(i); anchor.setRow2(i + 3);
                            var comment = drawing.createCellComment(anchor);
                            comment.setAuthor("SysFati");
                            comment.setString(workbook.getCreationHelper().createRichTextString("Valor decimal exato em texto: excede a precisão numérica segura do Excel."));
                            cell.setCellComment(comment);
                        }
                    } else if (value instanceof LocalDate day && day.getYear() >= 1900) {
                        cell.setCellValue(day.atStartOfDay());
                        cell.setCellStyle(date);
                    } else {
                        // Nunca interpretar códigos ou descrições do usuário como números/fórmulas.
                        cell.setCellValue(value == null ? "" : value.toString());
                    }
                    sheet.setColumnWidth(j, 6500);
                }
            }
            sheet.createFreezePane(0, 1);
            workbook.write(output);
            return Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException ex) { throw new IllegalStateException("Não foi possível gerar a planilha.", ex); }
    }

    public static List<List<String>> ler(String base64, List<String> cabecalho) {
        if (base64 == null || base64.length() > 2_800_000) throw new RegraViolada("Arquivo deve ter até 2 MB.");
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (bytes.length > 2_000_000) throw new RegraViolada("Arquivo deve ter até 2 MB.");
            try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                if (workbook.getNumberOfSheets() != 1) throw new RegraViolada("Use uma única aba no formato exportado pelo SysFati.");
                var sheet = workbook.getSheetAt(0);
                if (sheet.getLastRowNum() > 2000) throw new RegraViolada("Limite de 2000 contas por arquivo.");
                List<List<String>> linhas = new ArrayList<>();
                for (int i = 0; i <= sheet.getLastRowNum(); i++) {
                    var row = sheet.getRow(i);
                    if (row == null || row.getLastCellNum() > cabecalho.size()) throw new RegraViolada("Linha " + (i + 1) + " fora do formato.");
                    List<String> valores = new ArrayList<>();
                    for (int j = 0; j < cabecalho.size(); j++) {
                        var cell = row.getCell(j);
                        if (cell != null && cell.getCellType() != CellType.STRING && cell.getCellType() != CellType.BLANK)
                            throw new RegraViolada("Linha " + (i + 1) + ": use células de texto, sem fórmulas.");
                        valores.add(cell == null ? "" : cell.getStringCellValue().trim());
                    }
                    if (i == 0 && !valores.equals(cabecalho)) throw new RegraViolada("Cabeçalho diferente do modelo exportado.");
                    if (i > 0 && valores.stream().anyMatch(v -> !v.isEmpty())) linhas.add(valores);
                }
                return linhas;
            }
        } catch (RegraViolada ex) { throw ex; }
        catch (Exception ex) { throw new RegraViolada("Arquivo Excel inválido. Use o formato XLSX exportado pelo SysFati."); }
    }
}
