package io.github.carstenartur.document.font;

/** Common bounded operand stack and forward control flow for TrueType previews. */
abstract class TrueTypeProgram {
    static final class Unsupported extends RuntimeException {
        private static final long serialVersionUID=1L;
        Unsupported(){super(null,null,false,false);}
    }
    final int[] stack;
    int sp;
    TrueTypeProgram(int capacity){stack=new int[capacity];}
    abstract int next();
    final void push(int n){if(sp>=stack.length)throw new Unsupported();stack[sp++]=n;}
    final int pop(){if(sp==0)throw new Unsupported();return stack[--sp];}
    final boolean literals(int op,boolean active){
        if(op!=64&&op!=65&&(op<176||op>191))return false;
        int n=op<176?next():1+(op&7);
        boolean word=op==65||op>=184;
        for(int j=0;j<n;j++){
            int v=word?(short)(next()*256+next()):next();
            if(active)push(v);
        }
        return true;
    }
    final int condition(int op,int skip){
        if(skip!=0){
            if(op==88)return skip+1;
            if(op==89||op==27&&skip==1)return skip-1;
            return skip;
        }
        switch(op){
            case 80 -> {int b=pop();push(pop()<b?1:0);}
            case 83 -> {int b=pop();push(pop()>=b?1:0);}
            case 84 -> push(pop()==pop()?1:0);
            case 88 -> {if(pop()==0)return 1;}
            case 27 -> {return 1;}
            case 89 -> { }
            default -> throw new Unsupported();
        }
        return 0;
    }
}
