import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strict transport JSON only; native game objects are never reflected or stringified. */
public final class NativeAgentJson {
    public static final int MAX_DEPTH=16,MAX_NODES=12000,MAX_STRING=65536;
    private NativeAgentJson() {}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("invalid_json");}

    public static Object parse(String source) {
        try {
            if(source==null)throw invalid();
            Parser parser=new Parser(source);Object value=parser.value(0);parser.space();
            if(parser.offset!=source.length())throw invalid();
            return value;
        }catch(RuntimeException failure){throw invalid();}
    }
    public static String stringify(Object value){return encode(value,false);}
    public static String canonical(Object value){return encode(value,true);}
    private static String encode(Object value,boolean canonical) {
        try {Writer writer=new Writer(canonical);writer.value(value,0);return writer.out.toString();}
        catch(RuntimeException failure){throw invalid();}
    }
    private static void validString(String text) {
        if(text.length()>MAX_STRING)throw invalid();
        for(int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if(Character.isHighSurrogate(c)) {
                if(++i>=text.length()||!Character.isLowSurrogate(text.charAt(i)))throw invalid();
            }else if(Character.isLowSurrogate(c))throw invalid();
        }
    }
    private static final class Limit {
        int nodes;
        void node(){if(++nodes>MAX_NODES)throw invalid();}
        void container(int depth){if(depth>MAX_DEPTH)throw invalid();}
    }
    private static final class Parser {
        final String source;final Limit limit=new Limit();int offset;
        Parser(String source){this.source=source;}
        void space(){while(offset<source.length()&&" \t\r\n".indexOf(source.charAt(offset))>=0)offset++;}
        char take(){if(offset>=source.length())throw invalid();return source.charAt(offset++);}
        boolean consume(char expected){if(offset<source.length()&&source.charAt(offset)==expected){offset++;return true;}return false;}
        Object value(int depth) {
            limit.node();space();if(offset>=source.length())throw invalid();char c=source.charAt(offset);
            if(c=='{')return object(depth+1);
            if(c=='[')return array(depth+1);
            if(c=='"')return string();
            if(c=='t'){literal("true");return Boolean.TRUE;}
            if(c=='f'){literal("false");return Boolean.FALSE;}
            if(c=='n'){literal("null");return null;}
            if(c=='-'||digit(c))return number();
            throw invalid();
        }
        void literal(String word){if(!source.startsWith(word,offset))throw invalid();offset+=word.length();}
        Map<String,Object> object(int depth) {
            limit.container(depth);offset++;space();Map<String,Object> result=new LinkedHashMap<>();
            if(consume('}'))return result;
            while(true) {
                space();if(offset>=source.length()||source.charAt(offset)!='"')throw invalid();
                limit.node();String key=string();if(result.containsKey(key))throw invalid();
                space();if(!consume(':'))throw invalid();result.put(key,value(depth));space();
                if(consume('}'))return result;if(!consume(','))throw invalid();
            }
        }
        List<Object> array(int depth) {
            limit.container(depth);offset++;space();List<Object> result=new ArrayList<>();
            if(consume(']'))return result;
            while(true){result.add(value(depth));space();if(consume(']'))return result;if(!consume(','))throw invalid();}
        }
        String string() {
            if(take()!='"')throw invalid();StringBuilder text=new StringBuilder();
            while(true) {
                char c=take();if(c=='"'){String value=text.toString();validString(value);return value;}
                if(c<0x20)throw invalid();
                if(c=='\\') {
                    c=take();
                    switch(c) {
                        case '"':case '\\':case '/':text.append(c);break;
                        case 'b':text.append('\b');break;
                        case 'f':text.append('\f');break;
                        case 'n':text.append('\n');break;
                        case 'r':text.append('\r');break;
                        case 't':text.append('\t');break;
                        case 'u':
                            int code=0;
                            for(int j=0;j<4;j++){char h=take();int v=h>='0'&&h<='9'?h-'0':h>='a'&&h<='f'?h-'a'+10:h>='A'&&h<='F'?h-'A'+10:-1;if(v<0)throw invalid();code=(code<<4)|v;}
                            text.append((char)code);break;
                        default:throw invalid();
                    }
                }else text.append(c);
                if(text.length()>MAX_STRING)throw invalid();
            }
        }
        static boolean digit(char c){return c>='0'&&c<='9';}
        BigDecimal number() {
            int start=offset;consume('-');if(offset>=source.length())throw invalid();
            if(consume('0')){if(offset<source.length()&&digit(source.charAt(offset)))throw invalid();}
            else {if(!digit(source.charAt(offset)))throw invalid();while(offset<source.length()&&digit(source.charAt(offset)))offset++;}
            if(consume('.')){int digits=offset;while(offset<source.length()&&digit(source.charAt(offset)))offset++;if(offset==digits)throw invalid();}
            if(offset<source.length()&&(source.charAt(offset)=='e'||source.charAt(offset)=='E')) {
                offset++;if(!consume('+'))consume('-');int digits=offset;
                while(offset<source.length()&&digit(source.charAt(offset)))offset++;
                if(offset==digits)throw invalid();
            }
            return new BigDecimal(source.substring(start,offset));
        }
    }
    private static final class Writer {
        final StringBuilder out=new StringBuilder();final Limit limit=new Limit();final boolean canonical;
        Writer(boolean canonical){this.canonical=canonical;}
        void value(Object value,int depth) {
            limit.node();
            if(value==null){out.append("null");return;}
            if(value instanceof String){string((String)value);return;}
            if(value instanceof Boolean){out.append(((Boolean)value)?"true":"false");return;}
            if(value instanceof Number){number((Number)value);return;}
            if(value instanceof Map<?,?>) {
                limit.container(depth+1);Map<?,?> object=(Map<?,?>)value;List<String> keys=new ArrayList<>();
                for(Object key:object.keySet()){if(!(key instanceof String)||keys.size()>=MAX_NODES)throw invalid();keys.add((String)key);}
                if(canonical)Collections.sort(keys);out.append('{');boolean comma=false;
                for(String key:keys){limit.node();if(comma)out.append(',');comma=true;string(key);out.append(':');value(object.get(key),depth+1);}
                out.append('}');return;
            }
            if(value instanceof List<?>) {
                limit.container(depth+1);out.append('[');boolean comma=false;
                for(Object element:(List<?>)value){if(comma)out.append(',');comma=true;value(element,depth+1);}
                out.append(']');return;
            }
            throw invalid();
        }
        void number(Number value) {
            if(!(value instanceof BigDecimal||value instanceof BigInteger||value instanceof Byte||value instanceof Short||value instanceof Integer||value instanceof Long||value instanceof Float||value instanceof Double))throw invalid();
            if(value instanceof Float&&!Float.isFinite(value.floatValue())||value instanceof Double&&!Double.isFinite(value.doubleValue()))throw invalid();
            BigDecimal decimal=value instanceof BigDecimal?(BigDecimal)value:new BigDecimal(value.toString());
            String text=canonical?(decimal.signum()==0?"0":decimal.stripTrailingZeros().toString()):decimal.toString();
            if(text.length()>MAX_STRING)throw invalid();out.append(text);
        }
        void string(String text) {
            validString(text);out.append('"');
            for(int i=0;i<text.length();i++) {
                char c=text.charAt(i);
                switch(c) {
                    case '"':out.append("\\\"");break;
                    case '\\':out.append("\\\\");break;
                    case '\b':out.append("\\b");break;
                    case '\f':out.append("\\f");break;
                    case '\n':out.append("\\n");break;
                    case '\r':out.append("\\r");break;
                    case '\t':out.append("\\t");break;
                    default:
                        if(c<0x20){out.append("\\u00");out.append("0123456789abcdef".charAt(c>>4));out.append("0123456789abcdef".charAt(c&15));}
                        else out.append(c);
                }
            }
            out.append('"');
        }
    }
}
