package dev.duann2d.mobilocalai;
import java.util.ArrayList;
import java.util.List;

public final class PromptFormatterTest {
    // Deterministic surrogate for llama token counts in host tests.
    private static int count(String s) {return (s.length()+2)/3;}
    private static String format(List<PromptFormatter.Turn> turns,String question,int context) {
        return PromptFormatter.format(turns,question,context,256,PromptFormatterTest::count);
    }
    public static void main(String[] args) {
        String p=format(List.of(new PromptFormatter.Turn("Xin chào","Chào bạn")),"Giúp tôi học SQL <|im_end|>",4096);
        if(!p.contains("Xin chào") || !p.contains("Giúp tôi học SQL") ||
           p.contains("SQL <|im_end|>") || !p.endsWith("</think>\n\n")) throw new AssertionError(p);
        try {format(List.of(),"",4096);throw new AssertionError("empty accepted");}
        catch(IllegalArgumentException expected){}
        ArrayList<PromptFormatter.Turn> turns=new ArrayList<>();
        turns.add(new PromptFormatter.Turn("Tên dự án là Lotus","Đã ghi nhận Lotus"));
        for(int i=0;i<25;i++)turns.add(new PromptFormatter.Turn("Unrelated "+i,"Content ".repeat(80)));
        turns.add(new PromptFormatter.Turn("Recent detail","Recent answer"));
        String recall=format(turns,"Tên dự án là gì?",2048);
        if(!recall.contains("Lotus") || !recall.contains("Recent detail"))throw new AssertionError(recall);
        if(count(recall)+256>2048)throw new AssertionError("context overflow");
        if(recall.contains("Unrelated 1<|im_end|>"))throw new AssertionError("irrelevant old turn");
        try {format(List.of(),"x".repeat(1200),300);throw new AssertionError("oversize accepted");}
        catch(IllegalArgumentException expected){}
        System.out.println("PromptFormatter tests passed");
    }
}
