package io.github.carstenartur.document.font;

/** Reader for decrypted Type 1 charstrings (not Type 2/CFF). */
public final class Type1CharStringReader {
    public record Token(boolean number,int value) {}
    private static final Token[] SINGLE=singleTokens();
    private static Token[] singleTokens(){
        var result=new Token[247];
        for(int i=0;i<result.length;i++)result[i]=i>=32?new Token(true,i-139):new Token(false,i);
        return result;
    }
    private final byte[] bytes;
    private int position;
    public Type1CharStringReader(byte[] bytes,int limit){
        if(limit<0||bytes.length>limit)throw new IllegalArgumentException("charstring limit");
        this.bytes=bytes.clone();
    }
    private int read(){
        if(position>=bytes.length)throw new IllegalArgumentException("truncated charstring");
        return Byte.toUnsignedInt(bytes[position++]);
    }
    private boolean number;
    private int value;
    public boolean number(){return number;}
    public int value(){return value;}
    public boolean advance(){
        if(position==bytes.length)return false;
        int b=read();
        number=b>=32;
        if(b>=32&&b<=246)value=b-139;
        else if(b>=247&&b<=250)value=(b-247)*256+read()+108;
        else if(b>=251&&b<=254)value=-(b-251)*256-read()-108;
        else if(b==255)value=(read()<<24)|(read()<<16)|(read()<<8)|read();
        else if(b==12)value=0x0c00|read();
        else value=b;
        return true;
    }
    public Token next(){
        if(!advance())return null;
        if(number&&value>=-107&&value<=107)return SINGLE[value+139];
        if(!number&&value>=0&&value<32)return SINGLE[value];
        return new Token(number,value);
    }
}
