package com.example.elderly.service.reports;

import com.example.elderly.common.exception.BusinessException;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.List;

final class PdfReport implements ReportWriter {
    private final PDDocument doc=new PDDocument();
    private final PDType0Font font;
    private final String title;
    private PDPageContentStream page;
    private float y;

    PdfReport(String title,String configured) throws IOException{
        this.title=title;
        Path path=List.of(configured,"C:/Windows/Fonts/simhei.ttf","C:/Windows/Fonts/simkai.ttf",
                "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttf","/usr/share/fonts/truetype/noto/NotoSansSC-Regular.ttf")
                .stream().filter(s->!s.isBlank()).map(Path::of).filter(Files::isRegularFile).findFirst()
                .orElseThrow(()->new BusinessException(500,"未找到中文字体，请配置 APP_REPORTS_FONT 指向中文 TTF"));
        font=PDType0Font.load(doc,path.toFile());
        doc.getDocumentInformation().setTitle(title);
        openPage();
    }
    private void openPage() throws IOException{
        if(page!=null)page.close();
        PDPage sheet=new PDPage(PDRectangle.A4);
        doc.addPage(sheet);
        page=new PDPageContentStream(doc,sheet);
        page.setNonStrokingColor(0.06f,0.29f,0.38f);
        page.addRect(0,756,596,86);
        page.fill();
        page.setNonStrokingColor(1f,1f,1f);
        text(title,42,790,20);
        text("朝夕护行    "+LocalDate.now(),400,792,10);
        page.setNonStrokingColor(0.26f,0.36f,0.43f);
        text("第 "+doc.getNumberOfPages()+" 页",501,26,10);
        text("内部业务资料   请妥善保管",42,26,10);
        y=724;
    }
    private void text(String value,float x,float top,float size)throws IOException{
        page.beginText();
        page.setFont(font,size);
        page.newLineAtOffset(x,top);
        page.showText(value);
        page.endText();
    }
    private void output(String line) throws IOException{
        if(y<55)openPage();
        page.setNonStrokingColor(0.11f,0.20f,0.26f);
        text(line,44,y,11);
        y-=19;
    }
    public void line(String value)throws IOException{
        StringBuilder buffer=new StringBuilder();
        float width=0;
        for(int offset=0;offset<value.length();){
            int code=value.codePointAt(offset);
            offset+=Character.charCount(code);
            if(code==10){output(buffer.toString());buffer.setLength(0);width=0;continue;}
            String glyph=Character.isISOControl(code)?" ":new String(Character.toChars(code));
            float size;
            try{size=font.getStringWidth(glyph)*0.011f;}
            catch(IllegalArgumentException unsupported){glyph="?";size=7;}
            if(width+size>505){output(buffer.toString());buffer.setLength(0);width=0;}
            buffer.append(glyph);
            width+=size;
        }
        if(!buffer.isEmpty())output(buffer.toString());
    }
    public void row(String[] labels,Object[] values)throws IOException{
        if(y<135)openPage();
        page.setStrokingColor(0.74f,0.84f,0.86f);
        page.moveTo(42,y+9);page.lineTo(552,y+9);page.stroke();
        y-=12;
        for(int i=0;i<labels.length;i++)line(labels[i]+"    "+(String.valueOf(values[i]).isBlank()?"暂无数据":values[i]));
        y-=8;
    }
    public void finish(Path path)throws IOException{
        page.close();page=null;doc.save(path.toFile());
    }
    public void close()throws IOException{try{if(page!=null)page.close();}finally{doc.close();}}
}
