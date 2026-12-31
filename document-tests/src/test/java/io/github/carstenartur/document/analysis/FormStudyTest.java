// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormStudyTest {
    private static int[] raster() {
        int[] pixels=new int[12*16];
        Arrays.fill(pixels,0xffffffff);
        pixels[0]=pixels[1]=0xff000000;
        return pixels;
    }

    private static String page(FormStudy study,int number,int[] pixels) {
        study.beginSide(12,16);
        study.strip(0,16,pixels);
        return study.finishSide(number);
    }

    @Test void rareChangesAreReclassifiedWhenAnotherVariantAppears() {
        var study=new FormStudy();
        var image=raster();
        assertTrue(page(study,1,image).contains("\"regions\":\"??."));
        image[191]=0xff000000;
        assertTrue(page(study,2,image).contains("\"regions\":\"FF."));
        String third=page(study,3,image);
        assertTrue(third.contains("V\",\"outliers\":[[191,1]]"));
        image[191]=0xff123456;
        assertTrue(page(study,4,image).contains("V\",\"outliers\":[]"));
        image[0]=0xff998877;
        assertTrue(page(study,5,image).contains("\"outliers\":[[0,5]]"));
        assertTrue(study.json().contains("\"pages\":[1, 2, 3, 4, 5]"));
    }

    @Test void orderedStripsIgnoreTrailingBufferAndAlpha() {
        var study=new FormStudy();
        var image=raster();
        var buffer=image.clone();
        buffer[0]=0;
        buffer[100]=0;
        study.beginSide(12,16);
        study.strip(0,3,buffer);
        Arrays.fill(buffer,0xffffff);
        study.strip(3,13,buffer);
        Arrays.fill(buffer,0);
        study.finishSide(1);
        assertFalse(page(study,2,image).contains("V"));
        assertTrue(study.json().contains("\"pages\":[1, 2]"));
    }

    @Test void whiteSpaceAloneAndDifferentPaperSizesNeverMergePrintedForms() {
        var study=new FormStudy();
        var image=raster();
        page(study,1,image);
        Arrays.fill(image,0xffffff);
        image[12]=0;
        assertTrue(page(study,2,image).contains("\"family\":2,"));
        image[12]=0xffffff;
        assertTrue(page(study,3,image).contains("\"family\":3,"));
        assertTrue(page(study,4,image).contains("\"family\":3,"));
        study.beginSide(16,12);
        study.strip(0,12,image);
        assertTrue(study.finishSide(5).contains("\"family\":4,"));
    }

    @Test void capNewLayoutsAndContinueMatchingExistingOnes() {
        var study=new FormStudy();
        var image=raster();
        image[1]=0xffffff;
        for (int i=1;i<=65;i++) {
            image[0]=i;
            page(study,i,image);
        }
        assertTrue(study.json().contains("\"unclassified\":1"));
        image[0]=1;
        assertTrue(page(study,66,image).contains("\"family\":1,"));
    }

    @Test void failOnPartialOrDisorderedPixels() {
        var study=new FormStudy();
        assertThrows(IllegalArgumentException.class,()->study.beginSide(0,2));
        study.beginSide(12,16);
        assertThrows(IllegalArgumentException.class,()->study.strip(1,1,raster()));
        assertThrows(IllegalArgumentException.class,()->study.strip(0,2,new int[12]));
        assertThrows(IllegalStateException.class,()->study.finishSide(1));
        assertThrows(IllegalStateException.class,study::json);
    }
}
