#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

layout(std140) uniform SkinInstance {
    mat4 SkinPose;
    mat4 SkinNormal;
    ivec4 SkinUV;
    vec4 SkinOutline;
    vec4 SkinParams;
};

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
out vec2 texCoord0;

#ifdef AW_OUTLINE
out vec4 vertexColor;
#else
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:light.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

out float cylindricalVertexDistance;
out float sphericalVertexDistance;

#ifdef PER_FACE_LIGHTING
out vec4 vertexPerFaceColorFront;
out vec4 vertexPerFaceColorBack;
#else
out vec4 vertexColor;
#endif
#ifndef EMISSIVE
uniform sampler2D Sampler2;
out vec4 lightMapColor;
#endif
#ifndef NO_OVERLAY
uniform sampler2D Sampler1;
out vec4 overlayColor;
#endif
#endif

void main() {
    vec4 world = SkinPose * vec4(Position, 1.0);
    gl_Position = ProjMat * (ModelViewMat * world);
    // 26.2 uses reversed depth. Keep the bias relative to clip depth.
    gl_Position.z += gl_Position.z * SkinParams.y * 1.1920929e-7;
    texCoord0 = UV0 + vec2(0.0, SkinParams.x);
#ifdef AW_OUTLINE
    vertexColor = SkinOutline;
#else
    cylindricalVertexDistance = fog_cylindrical_distance(world.xyz);
    sphericalVertexDistance = fog_spherical_distance(world.xyz);
#ifndef NO_OVERLAY
    overlayColor = texelFetch(Sampler1, SkinUV.zw, 0);
#endif
#ifndef EMISSIVE
    lightMapColor = sample_lightmap(Sampler2, SkinUV.xy);
#endif
    vec3 normal = mat3(SkinNormal) * Normal;
    normal *= inversesqrt(max(dot(normal, normal), 1e-12));
#ifdef PER_FACE_LIGHTING
    vec2 lighting = minecraft_compute_light(Light0_Direction, Light1_Direction, normal);
    vertexPerFaceColorFront = minecraft_mix_light_separate(lighting, Color);
    vertexPerFaceColorBack = minecraft_mix_light_separate(-lighting, Color);
#elif defined(NO_CARDINAL_LIGHTING)
    vertexColor = Color;
#else
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, normal, Color);
#endif
#endif
}
