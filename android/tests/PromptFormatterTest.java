package dev.duann2d.mobilocalai;
import java.util.List;
public final class PromptFormatterTest {
    public static void main(String[] args) {
        String p=PromptFormatter.format(List.of(new PromptFormatter.Turn("Xin chào","Chào bạn")),"Giúp tôi học SQL <|im_end|>");
        if(!p.contains("Xin chào") || !p.contains("Giúp tôi học SQL") ||
           p.contains("SQL <|im_end|>") || !p.endsWith("</think>\n\n")) throw new AssertionError(p);
        try {PromptFormatter.format(List.of(),"");throw new AssertionError("empty accepted");}
        catch(IllegalArgumentException expected){}
        System.out.println("PromptFormatter tests passed");
    }
}
