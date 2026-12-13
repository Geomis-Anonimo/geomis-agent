package com.geomis.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImageServiceTest {

    @Test
    void formatoPelosBytes() {
        assertEquals("image/jpeg", ImageService.tipo(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}));
        assertEquals("image/png", ImageService.tipo(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0}));
        assertEquals("image/gif", ImageService.tipo("GIF89a....".getBytes()));
        assertEquals("image/webp", ImageService.tipo("RIFF\0\0\0\0WEBPVP8 ".getBytes()));
    }

    @Test
    void recusaOQueNaoEImagem() {
        assertNull(ImageService.tipo("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes()));
        assertNull(ImageService.tipo("%PDF-1.7".getBytes()));
        assertNull(ImageService.tipo(new byte[0]));
        assertNull(ImageService.tipo("RIFF\0\0\0\0WAVEfmt ".getBytes()));
    }
}
