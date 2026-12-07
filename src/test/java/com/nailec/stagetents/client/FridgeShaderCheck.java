package com.nailec.stagetents.client;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL32C.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Compiles and links the actual shader in a hidden OpenGL context. No world or Minecraft client is launched. */
public final class FridgeShaderCheck {
    static String resource(String path) throws IOException {
        try (InputStream in = FridgeShaderCheck.class.getResourceAsStream("/assets/minecraft/shaders/"+path)) {
            if (in==null) throw new IOException("Missing vanilla shader " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    static String expand(String source) throws IOException {
        for (String name : new String[]{"light.glsl","fog.glsl"}) {
            source = source.replace("#moj_import <"+name+">", resource("include/"+name).replaceAll("(?m)^#version.*$", ""));
        }
        return source;
    }
    static int compile(int type, String source) throws IOException {
        int shader=glCreateShader(type);
        glShaderSource(shader,expand(source)); glCompileShader(shader);
        if (glGetShaderi(shader,GL_COMPILE_STATUS)==GL_FALSE) throw new AssertionError(glGetShaderInfoLog(shader));
        return shader;
    }
    public static void main(String[] args) throws Exception {
        if (!GLFW.glfwInit()) throw new AssertionError("GLFW initialization failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,2);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE,GLFW.GLFW_OPENGL_CORE_PROFILE);
        long window=GLFW.glfwCreateWindow(32,32,"StageTents shader check",0,0);
        if (window==0) throw new AssertionError("Hidden OpenGL context unavailable");
        try {
            GLFW.glfwMakeContextCurrent(window); GL.createCapabilities();
            int vs=compile(GL_VERTEX_SHADER,Files.readString(Path.of("src/main/resources/assets/stagetents/shaders/core/fridge.vsh")));
            int fs=compile(GL_FRAGMENT_SHADER,resource("core/rendertype_entity_cutout.fsh"));
            int program=glCreateProgram(); glAttachShader(program,vs); glAttachShader(program,fs); attributes(program); glLinkProgram(program);
            if (glGetProgrami(program,GL_LINK_STATUS)==GL_FALSE) throw new AssertionError(glGetProgramInfoLog(program));
            for (String uniform : new String[]{"FridgePose","FridgeNormal","FridgeLight","Sampler0","Sampler1","Sampler2"}) {
                if (glGetUniformLocation(program,uniform)<0) throw new AssertionError("Missing uniform " + uniform);
            }
            System.out.println("Fridge shader compiled and linked on " + glGetString(GL_RENDERER) + " / " + glGetString(GL_VERSION));
            comparePixels(program, fs);
            glDeleteProgram(program); glDeleteShader(vs); glDeleteShader(fs);
        } finally {
            GLFW.glfwDestroyWindow(window); GLFW.glfwTerminate();
        }
    }
    static void attributes(int program) {
        String[] names={"Position","Color","UV0","UV1","UV2","Normal"};
        for (int i=0;i<names.length;i++) glBindAttribLocation(program,i,names[i]);
    }
    static void matrix(int program,String name,org.joml.Matrix4f matrix) {
        glUniformMatrix4fv(glGetUniformLocation(program,name),false,matrix.get(new float[16]));
    }
    static void comparePixels(int gpu, int fragment) throws Exception {
        int vs=compile(GL_VERTEX_SHADER,resource("core/rendertype_entity_cutout.vsh"));
        int cpu=glCreateProgram(); glAttachShader(cpu,vs); glAttachShader(cpu,fragment); attributes(cpu); glLinkProgram(cpu);
        if (glGetProgrami(cpu,GL_LINK_STATUS)==GL_FALSE) throw new AssertionError(glGetProgramInfoLog(cpu));
        int white=texture(0,1,1,false), overlay=texture(1,16,16,false), lightmap=texture(2,16,16,true);
        var image=new com.mojang.blaze3d.platform.NativeImage(16,16,false);
        try (var contents=new net.minecraft.client.renderer.texture.SpriteContents(
                new net.minecraft.resources.ResourceLocation("stagetents","test"),
                new net.minecraft.client.resources.metadata.animation.FrameSize(16,16),image,
                net.minecraft.client.resources.metadata.animation.AnimationMetadataSection.EMPTY)) {
            var sprite=new RenderSubmissionCheck.Sprite(contents);
            MeshKit.Mesh mesh=DrinksFridgeRenderer.build(42);
            int vao=glGenVertexArrays(); glBindVertexArray(vao);
            int vbo=glGenBuffers(), ebo=glGenBuffers();
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,ebo);
            int[] indices=new int[mesh.quads*6];
            for (int q=0;q<mesh.quads;q++) {
                int v=q*4,o=q*6; indices[o]=v;indices[o+1]=v+1;indices[o+2]=v+2;
                indices[o+3]=v+2;indices[o+4]=v+3;indices[o+5]=v;
            }
            glBufferData(GL_ELEMENT_ARRAY_BUFFER,indices,GL_STATIC_DRAW);
            glBindBuffer(GL_ARRAY_BUFFER,vbo);
            glVertexAttribPointer(0,3,GL_FLOAT,false,36,0L);
            glVertexAttribPointer(1,4,GL_UNSIGNED_BYTE,true,36,12L);
            glVertexAttribPointer(2,2,GL_FLOAT,false,36,16L);
            glVertexAttribIPointer(3,2,GL_SHORT,36,24L);
            glVertexAttribIPointer(4,2,GL_SHORT,36,28L);
            glVertexAttribPointer(5,3,GL_BYTE,true,36,32L);
            for(int i=0;i<6;i++) glEnableVertexAttribArray(i);
            glViewport(0,0,32,32); glEnable(GL_DEPTH_TEST); glEnable(GL_CULL_FACE); glDisable(GL_DITHER);
            long differing=0,total=0, drawnPixels=0; int maxDifference=0;
            for(int view=0;view<8;view++) {
                var pose=new com.mojang.blaze3d.vertex.PoseStack();
                pose.translate(-0.5,-0.9,-3.0);
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees((view-4)*3));
                pose.translate(0.5,0,0.5);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(view*45));
                pose.translate(-0.5,0,-0.5);
                int packedLight=net.minecraft.client.renderer.LightTexture.pack(12,view%2==0?15:2);
                byte[][] pixels=new byte[2][];
                for(int path=0;path<2;path++) {
                    int program=path==0?cpu:gpu;
                    glUseProgram(program); matrix(program,"ModelViewMat",new org.joml.Matrix4f());
                    matrix(program,"ProjMat",new org.joml.Matrix4f().perspective((float)Math.PI/3,1,0.1F,100));
                    glUniformMatrix3fv(glGetUniformLocation(program,"IViewRotMat"),false,new float[]{1,0,0,0,1,0,0,0,1});
                    glUniform4f(glGetUniformLocation(program,"ColorModulator"),1,1,1,1);
                    glUniform3f(glGetUniformLocation(program,"Light0_Direction"),0.2F,1,-0.7F);
                    glUniform3f(glGetUniformLocation(program,"Light1_Direction"),-0.2F,1,0.7F);
                    glUniform1f(glGetUniformLocation(program,"FogStart"),2);
                    glUniform1f(glGetUniformLocation(program,"FogEnd"),6);
                    glUniform1i(glGetUniformLocation(program,"FogShape"),view%2);
                    glUniform4f(glGetUniformLocation(program,"FogColor"),0.2F,0.3F,0.4F,1);
                    glUniform1i(glGetUniformLocation(program,"Sampler0"),0);
                    glUniform1i(glGetUniformLocation(program,"Sampler1"),1);
                    glUniform1i(glGetUniformLocation(program,"Sampler2"),2);
                    if (path==1) {
                        matrix(program,"FridgePose",pose.last().pose());
                        var n=pose.last().normal();
                        glUniform3f(glGetUniformLocation(program,"FridgeNormal"),FridgeGpu.normal(n.m10()),FridgeGpu.normal(n.m11()),FridgeGpu.normal(n.m12()));
                        glUniform2f(glGetUniformLocation(program,"FridgeLight"),12,view%2==0?15:2);
                    }
                    var bb=new com.mojang.blaze3d.vertex.BufferBuilder(1<<20);
                    bb.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY);
                    mesh.draw(path==0?pose.last():new com.mojang.blaze3d.vertex.PoseStack().last(),bb,sprite,sprite,path==0?packedLight:0);
                    var data=bb.end(); glBufferData(GL_ARRAY_BUFFER,data.vertexBuffer(),GL_STATIC_DRAW); data.release();
                    glClearColor(0,0,0,1); glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
                    glDrawElements(GL_TRIANGLES,indices.length,GL_UNSIGNED_INT,0L);
                    java.nio.ByteBuffer read=org.lwjgl.BufferUtils.createByteBuffer(32*32*4);
                    glReadPixels(0,0,32,32,GL_RGBA,GL_UNSIGNED_BYTE,read);
                    pixels[path]=new byte[read.remaining()]; read.get(pixels[path]);
                }
                for(int i=0;i<pixels[0].length;i+=4) if ((pixels[0][i]|pixels[0][i+1]|pixels[0][i+2])!=0) drawnPixels++;
                for (int i=0;i<pixels[0].length;i++) {
                    int d=Math.abs((pixels[0][i]&255)-(pixels[1][i]&255));
                    maxDifference=Math.max(maxDifference,d); if(d>1) differing++; total++;
                }
            }
            if(drawnPixels<100) throw new AssertionError("Empty comparison render");
            if(differing>total/1000) throw new AssertionError("GPU/vanilla pixel mismatch: "+differing+"/"+total+" max="+maxDifference);
            System.out.println("GPU versus vanilla: 8 views, day/night, both fog shapes; channels differing >1/255="+differing+"/"+total+" maxChannelDifference="+maxDifference);
            glDeleteBuffers(vbo);glDeleteBuffers(ebo);glDeleteVertexArrays(vao);
        }
        glDeleteTextures(white);glDeleteTextures(overlay);glDeleteTextures(lightmap);glDeleteProgram(cpu);glDeleteShader(vs);
    }
    static int texture(int unit,int width,int height,boolean gradient) {
        int texture=glGenTextures(); glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,texture);
        java.nio.ByteBuffer bytes=org.lwjgl.BufferUtils.createByteBuffer(width*height*4);
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            bytes.put((byte)(gradient?40+x*14:255));bytes.put((byte)(gradient?40+y*14:255));
            bytes.put((byte)(gradient?40+(x+y)*7:255));bytes.put((byte)255);
        }
        bytes.flip();glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        return texture;
    }

}
