package dev.duann2d.mobilocalai;

import java.text.Normalizer;
import java.util.*;
import java.util.function.ToIntFunction;

/** Qwen3 ChatML with token-budgeted recent turns and lexical recall from the current conversation. */
final class PromptFormatter {
    static final int MAX_MESSAGE = 1200;
    static final int MAX_RESPONSE = 512;
    private static final Set<String> STOP = new HashSet<>(Arrays.asList(
        "the","a","an","is","it","to","of","in","and","i","me","my","you","your","what","how",
        "toi","ban","minh","la","va","co","cua","cho","gi","nao","nhu","mot","cac","nhung","ve","hay","da","duoc","khong"));
    static final class Turn {
        final String user, assistant;
        Turn(String user, String assistant) { this.user = user; this.assistant = assistant; }
    }
    static String sanitize(String value) {
        return value.replace("<|", "‹|").replace("|>", "|›")
                .replace("<think>", "‹think›").replace("</think>", "‹/think›");
    }
    private static Set<String> words(String text) {
        String normalized=Normalizer.normalize(text.toLowerCase(Locale.ROOT),Normalizer.Form.NFD)
            .replaceAll("\\p{M}+","").replace('đ','d');
        Set<String> result=new HashSet<>();
        for(String word:normalized.split("[^\\p{L}\\p{N}]+"))
            if(word.length()>1 && !STOP.contains(word))result.add(word);
        return result;
    }
    private static int relevance(Set<String> query, Turn turn) {
        Set<String> u=words(turn.user), a=words(turn.assistant);
        int score=0;
        for(String word:query) { if(u.contains(word))score+=3; if(a.contains(word))score++; }
        return score;
    }
    private static String render(List<Turn> history,String question,SortedSet<Integer> selected) {
        StringBuilder prompt = new StringBuilder("<|im_start|>system\nYou are a private on-device assistant. Answer in the user's language. Use Markdown when useful. Earlier conversation turns may be selectively recalled; do not invent missing details. If uncertain, say so.<|im_end|>\n");
        for(int index:selected) {
            Turn t=history.get(index);
            prompt.append("<|im_start|>user\n").append(sanitize(t.user)).append("<|im_end|>\n");
            prompt.append("<|im_start|>assistant\n").append(sanitize(t.assistant)).append("<|im_end|>\n");
        }
        return prompt.append("<|im_start|>user\n").append(sanitize(question))
                .append("<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n").toString();
    }
    private static boolean addIfFits(List<Turn> history,String question,TreeSet<Integer> chosen,
                                     int index,int limit,ToIntFunction<String> count) {
        if(chosen.contains(index))return true;
        chosen.add(index);
        int tokens=count.applyAsInt(render(history,question,chosen));
        if(tokens>0 && tokens<=limit)return true;
        chosen.remove(index); return false;
    }
    static String format(List<Turn> history,String question,int context,int outputTokens,
                         ToIntFunction<String> count) {
        if(question.trim().isEmpty() || question.length()>MAX_MESSAGE)
            throw new IllegalArgumentException("Enter 1–1200 characters.");
        if(outputTokens<1 || context<=outputTokens)throw new IllegalArgumentException("Invalid context budget.");
        TreeSet<Integer> chosen=new TreeSet<>();
        int limit=context-outputTokens;
        int base=count.applyAsInt(render(history,question,chosen));
        if(base<=0 || base>limit)throw new IllegalArgumentException("Message exceeds context. Try a shorter message.");
        int recentLimit=base+(limit-base)*7/10;
        int size=history.size();
        // Prioritize the immediate previous turns while reserving room for older relevant memories.
        for(int i=size-1;i>=Math.max(0,size-6);i--)
            addIfFits(history,question,chosen,i,recentLimit,count);
        if(chosen.isEmpty() && size>0)addIfFits(history,question,chosen,size-1,limit,count);
        Set<String> query=words(question);
        ArrayList<int[]> ranked=new ArrayList<>();
        for(int i=0;i<size;i++) {
            if(chosen.contains(i))continue;
            int score=relevance(query,history.get(i));
            if(score>0)ranked.add(new int[]{i,score});
        }
        ranked.sort((a,b)->a[1]!=b[1]?Integer.compare(b[1],a[1]):Integer.compare(b[0],a[0]));
        int memories=0, inspected=0;
        for(int[] match:ranked) {
            if(++inspected>48)break;
            if(addIfFits(history,question,chosen,match[0],limit,count) && ++memories>=4)break;
        }
        // Keep the initial conversation goal if it fits, then use remaining capacity for recent turns.
        if(size>0)addIfFits(history,question,chosen,0,limit,count);
        for(int i=size-1;i>=Math.max(0,size-8);i--)
            addIfFits(history,question,chosen,i,limit,count);
        return render(history,question,chosen);
    }
}
