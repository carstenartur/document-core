package io.github.carstenartur.document.desktop;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;

/** Check compatibility against an sRGB sample grid before embedding host profile data. */
public final class SrgbProfile {
    private SrgbProfile() {}
    public static final int MAX_PROFILE=16*1024*1024;

    public static byte[] verified(byte[] data){
        if(data.length>MAX_PROFILE)throw new IllegalArgumentException("ICC output profile too large");
        var icc=ICC_Profile.getInstance(data);
        if(icc.getColorSpaceType()!=ColorSpace.TYPE_RGB||icc.getProfileClass()!=ICC_Profile.CLASS_DISPLAY||
                (icc.getMajorVersion()!=2&&icc.getMajorVersion()!=4))
            throw new IllegalArgumentException("Expected an sRGB display profile (ICC v2 or v4)");
        var target=new java.awt.color.ICC_ColorSpace(icc);
        for(int r=0;r<=4;r++)for(int g=0;g<=4;g++)for(int b=0;b<=4;b++){
            float[] rgb={r/4f,g/4f,b/4f},converted=target.toRGB(rgb);
            for(int j=0;j<3;j++)if(!Float.isFinite(converted[j])||Math.abs(converted[j]-rgb[j])>.025)
                throw new IllegalArgumentException("Output profile is not compatible with sRGB");
        }
        return icc.getData();
    }
}
