package io.github.carstenartur.document.font;

/** Limited, forward-only control value preparation for a single face and pixel size.
 * Control values use signed 26.6 fixed point. Only the private copy is changed.
 * Unknown instructions, nested calls and exhausted budgets discard the whole result.
 */
public final class TrueTypeControl extends TrueTypeProgram {
    private final byte[] font;
    private final int[] values;
    private final int[] functions=new int[256],ends=new int[256];
    private final int size;
    private int pc,end,remaining=32768,cutIn=68;

    public record Prepared(int[] values,int cutIn){
        public Prepared { values=values.clone(); }
        @Override public int[] values(){return values.clone();}
        int size(){return values.length;}
        int at(int index){return values[index];}
    }

    private TrueTypeControl(byte[] data,int offset,int count,int size,int units){
        super(2048);
        this.size=size;
        font=data;
        values=new int[count];
        for(int i=0;i<count;i++){
            int v=(data[offset+2*i]<<8)|(data[offset+2*i+1]&255);
            values[i]=(int)Math.round(v*(64.0*size/units));
        }
    }
    public static Prepared prepare(byte[] data,int cvt,int count,int size,int units,int functions,int length,int prep,int bytes){
        if(count>4096||length>8192||bytes>8192)return null;
        var state=new TrueTypeControl(data,cvt,count,size,units);
        try{
            if(length>0)state.execute(functions,functions+length,true,false);
            state.sp=0;
            if(bytes>0)state.execute(prep,prep+bytes,false,false);
            return new Prepared(state.values,state.cutIn);
        }catch(Unsupported ignored){return null;}
    }
    @Override int next(){
        if(pc>=end||--remaining<0)throw new Unsupported();
        return font[pc++]&255;
    }
    private int index(int limit){
        int i=pop();
        if(i<0||i>=limit)throw new Unsupported();
        return i;
    }
    private void execute(int from,int to,boolean defining,boolean inFunction){
        pc=from;end=to;
        int skip=0,definition=-1;
        while(pc<end){
            int op=next();
            if(literals(op,definition<0&&skip==0))continue;
            if(definition>=0){
                if(op==45){ends[definition]=pc-1;definition=-1;}
            }else if(skip!=0||op==27||op>=80&&op<=89)skip=condition(op,skip);
            else switch(op){
                case 0,1 -> { /* Equal pixel scales on both axes. */ }
                case 29 -> {cutIn=pop();if(cutIn<0)throw new Unsupported();}
                case 32 -> {int v=pop();push(v);push(v);}
                case 33,133,141 -> pop();
                case 34 -> sp=0;
                case 35 -> {int a=pop(),b=pop();push(a);push(b);}
                case 37 -> {int n=pop();if(n<1||n>sp)throw new Unsupported();push(stack[sp-n]);}
                case 43 -> {
                    int id=index(functions.length);
                    if(inFunction||defining||ends[id]==0)throw new Unsupported();
                    int resume=pc;
                    execute(functions[id],ends[id],false,true);
                    pc=resume;end=to;
                }
                case 44 -> {
                    if(!defining)throw new Unsupported();
                    definition=index(functions.length);
                    functions[definition]=pc;
                }
                case 68 -> {
                    int value=pop();
                    if(value< -4194304||value>4194304)throw new Unsupported();
                    values[index(values.length)]=value;
                }
                case 69 -> push(values[index(values.length)]);
                case 75 -> push(size);
                case 96 -> push(pop()+pop());
                default -> throw new Unsupported();
            }
        }
        if(skip!=0||definition>=0)throw new Unsupported();
    }
}
