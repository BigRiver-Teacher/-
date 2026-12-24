package com.example.elderly.service.reports;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import java.io.*;
import java.nio.file.*;

final class ExcelReport implements ReportWriter {
    private final SXSSFWorkbook book=new SXSSFWorkbook(100);
    private final String title;
    private Sheet sheet;
    private int index;
    private final int columns;
    private final CellStyle heading=book.createCellStyle();
    private final CellStyle body=book.createCellStyle();

    ExcelReport(String title,String[] labels){
        this.title=title;
        columns=labels.length;
        book.setCompressTempFiles(true);
        Font font=book.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        heading.setFont(font);
        heading.setFillForegroundColor(IndexedColors.TEAL.getIndex());
        heading.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        heading.setVerticalAlignment(VerticalAlignment.CENTER);
        body.setWrapText(true);
        body.setVerticalAlignment(VerticalAlignment.CENTER);
        openSheet(labels);
    }
    private void openSheet(String[] labels){
        if (sheet != null) applyFilter();
        sheet=book.createSheet(title+(book.getNumberOfSheets()==0?"":"-"+(book.getNumberOfSheets()+1)));
        index=0;
        var row=sheet.createRow(index++);
        row.setHeightInPoints(26);
        for(int i=0;i<labels.length;i++){
            Cell cell=row.createCell(i);
            cell.setCellValue(labels[i]);
            cell.setCellStyle(heading);
            sheet.setColumnWidth(i,(labels[i].matches(".*(内容|备注|描述|风险|结果|措施|治疗|原因).*")?42:22)*256);
        }
        sheet.createFreezePane(1,1);
    }
    private void applyFilter(){
        sheet.setAutoFilter(new CellRangeAddress(0,index-1,0,columns-1));
    }

    public void row(String[] labels,Object[] values){
        if(index>=1048576)openSheet(labels);
        var row=sheet.createRow(index++);
        int lines=1;
        for(int i=0;i<values.length;i++){
            Cell cell=row.createCell(i);
            cell.setCellStyle(body);
            if(values[i] instanceof Number number)cell.setCellValue(number.doubleValue());
            else {
                String text=String.valueOf(values[i]);
                if(text.length()>32767)throw new com.example.elderly.common.exception.BusinessException(400,"字段超出 Excel 单元格长度限制");
                cell.setCellValue(text);
                int width = Math.max(10, sheet.getColumnWidth(i) / 512);
                int wrapped = text.lines().mapToInt(line -> Math.max(1, (line.length()+width-1)/width)).sum();
                lines = Math.max(lines, wrapped);
            }
        }
        row.setHeightInPoints(20*Math.min(12,lines));
    }
    public void finish(Path path) throws IOException{
        applyFilter();
        try(var out=Files.newOutputStream(path)){book.write(out);}
    }
    public void close() throws IOException{book.close();}
}
