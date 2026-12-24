package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.security.*;
import java.util.HexFormat;
import static com.example.elderly.care.CareAccess.*;

/** Camera canvas sends upright pixels without the preview strip or EXIF. Only the server renders stored text. */
record EvidenceImage(byte[] jpeg,String hash) {
    static EvidenceImage render(MultipartFile file,String line,String item){
        check(file!=null && !file.isEmpty() && file.getSize()<=10_485_760,"照片大小须在10MB以内");
        try(var in=ImageIO.createImageInputStream(file.getInputStream());var out=new ByteArrayOutputStream()){
            var readers=ImageIO.getImageReaders(in);check(readers.hasNext(),"照片格式无效");
            var reader=readers.next();BufferedImage source;
            try{
                reader.setInput(in);int w=reader.getWidth(0),h=reader.getHeight(0);
                check(w>=96 && h>=96 && (long)w*h<=12_000_000 && Math.max(w,h)<=5000,"照片尺寸无效");
                check(reader.getFormatName().matches("(?i)jpeg|png"),"仅支持 JPEG 或 PNG");
                source=reader.read(0);
            } finally {reader.dispose();}
            var digest=MessageDigest.getInstance("SHA-256");
            for(int y=0;y<source.getHeight();y++)for(int x=0;x<source.getWidth();x++){
                int p=source.getRGB(x,y);digest.update((byte)(p>>16));digest.update((byte)(p>>8));digest.update((byte)p);
            }
            int width=Math.max(800,Math.min(source.getWidth(),2048));
            int height=(int)Math.round((double)width*source.getHeight()/source.getWidth());
            check(height<=4096,"照片宽高比无效");
            int band=width/8;
            var image=new BufferedImage(width,height+band,BufferedImage.TYPE_INT_RGB);
            var g=image.createGraphics();
            try{
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(source,0,0,width,height,null);g.setColor(new Color(15,44,55));g.fillRect(0,height,width,band);
                g.setColor(Color.WHITE);
                draw(g,line,width,height+band*2/5);draw(g,item,width,height+band*4/5);
            } finally {g.dispose();}
            ImageIO.write(image,"jpeg",out);return new EvidenceImage(out.toByteArray(),HexFormat.of().formatHex(digest.digest()));
        }catch(IOException|NoSuchAlgorithmException ex){throw new BusinessException(400,"无法处理照片",ex);}
    }
    private static void draw(Graphics2D g,String line,int width,int y){
        var font=new Font(Font.SANS_SERIF,Font.PLAIN,width/36);
        check(font.canDisplayUpTo("朝夕护行")==-1,"服务器缺少中文字体，请联系管理员");
        g.setFont(font);int space=width-width/20;
        int length=g.getFontMetrics().stringWidth(line);
        if(length>space)g.setFont(font.deriveFont((float)font.getSize()*space/length));
        g.drawString(line,width/40,y);
    }
}
