#include "shader.hpp"
#include "egl.hpp"
#include "nis_coeff.hpp"

Shader::Shader(const char *vertexShader, const char *fragmentShader) {
    programId = glCreateProgram();
        
    int vertexShaderId = glCreateShader(GL_VERTEX_SHADER);
    glShaderSource(vertexShaderId, 1, &vertexShader, nullptr);
    glCompileShader(vertexShaderId);
    glAttachShader(programId, vertexShaderId);
    
    int fragmentShaderId = glCreateShader(GL_FRAGMENT_SHADER);
    glShaderSource(fragmentShaderId, 1, &fragmentShader, nullptr);
    glCompileShader(fragmentShaderId);
    glAttachShader(programId, fragmentShaderId);
    
    glLinkProgram(programId);

    GLint status = 0;
    glGetProgramiv(programId, GL_LINK_STATUS, &status);
    linked = status == GL_TRUE;
    
    glDeleteShader(vertexShaderId);
    glDeleteShader(fragmentShaderId);
    
    glGenBuffers(1, &bufferId);
    glBindBuffer(GL_ARRAY_BUFFER, bufferId);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quads), quads, GL_STATIC_DRAW);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

Shader::~Shader() {
    glDeleteProgram(programId);
    glDeleteBuffers(1, &bufferId);
}

void Shader::use() {
    glUseProgram(programId);
    
    glBindBuffer(GL_ARRAY_BUFFER, bufferId);
    
    int position = attributeLocations["position"];
        
    glEnableVertexAttribArray(position);
    glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, 0);
}

void Shader::disable() {
    glDisableVertexAttribArray(attributeLocations["position"]);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

int Shader::getAttributeLoc(const std::string& name) {
    return attributeLocations[name];
}

void Shader::locateGrade() {
    for (const char *name : { "gradeA", "gradeB", "gradeTint", "gradeShadow", "gradeLight", "gradeRows" })
        uniformLocations[name] = glGetUniformLocation(programId, name);
}

int Shader::getUniformLoc(const std::string& name) {
    return uniformLocations[name];
}

DrawableShader::DrawableShader(bool graded) : Shader(drawable_vert, withGrade(drawable_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["texture"] = glGetUniformLocation(programId, "texture");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["is_cursor"] = glGetUniformLocation(programId, "is_cursor");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    if (graded)
        locateGrade();
}

OverlayShader::OverlayShader() : Shader(overlay_vert, overlay_frag) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["texture"] = glGetUniformLocation(programId, "texture");
    uniformLocations["stickThumb"] = glGetUniformLocation(programId, "stickThumb");
    uniformLocations["tileSize"] = glGetUniformLocation(programId, "tileSize");
}

GsrShader::GsrShader(bool graded) : Shader(gsr_vert, withGrade(gsr_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["texture"] = glGetUniformLocation(programId, "ps0");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    uniformLocations["ViewportInfo"] = glGetUniformLocation(programId, "ViewportInfo");
    uniformLocations["edgeSharpness"] = glGetUniformLocation(programId, "edgeSharpness");
    if (graded)
        locateGrade();
}

FsrEasuShader::FsrEasuShader(bool graded) : Shader(fsr_easu_vert, withGrade(fsr_easu_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["texture"] = glGetUniformLocation(programId, "ps0");
    uniformLocations["ViewportInfo"] = glGetUniformLocation(programId, "ViewportInfo");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    if (graded)
        locateGrade();
}

FsrRcasShader::FsrRcasShader(bool graded) : Shader(fsr_rcas_vert, withGrade(fsr_rcas_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["texture"] = glGetUniformLocation(programId, "ps0");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    uniformLocations["texelSize"] = glGetUniformLocation(programId, "texelSize");
    uniformLocations["lobeScale"] = glGetUniformLocation(programId, "lobeScale");
    uniformLocations["quality"] = glGetUniformLocation(programId, "quality");
    if (graded)
        locateGrade();
}

NisShader::NisShader(bool graded) : Shader(nis_vert, withGrade(nis_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["texture"] = glGetUniformLocation(programId, "ps0");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    uniformLocations["ViewportInfo"] = glGetUniformLocation(programId, "ViewportInfo");
    uniformLocations["coeffTex"] = glGetUniformLocation(programId, "coeffTex");
    uniformLocations["sharpness"] = glGetUniformLocation(programId, "sharpness");
    uniformLocations["quality"] = glGetUniformLocation(programId, "quality");
    if (graded)
        locateGrade();

    glGenTextures(1, &coeffTexture);
    glBindTexture(GL_TEXTURE_2D, coeffTexture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 256, 1, 0, GL_RGBA, GL_FLOAT, &NIS_COEFFICIENTS[0][0]);
    glBindTexture(GL_TEXTURE_2D, 0);
}

NisShader::~NisShader() {
    if (coeffTexture != 0)
        glDeleteTextures(1, &coeffTexture);
}

RcasShader::RcasShader(bool graded) : Shader(rcas_vert, withGrade(rcas_frag, graded).c_str()) {
    attributeLocations["position"] = glGetAttribLocation(programId, "position");
    uniformLocations["viewSize"] = glGetUniformLocation(programId, "viewSize");
    uniformLocations["texture"] = glGetUniformLocation(programId, "ps0");
    uniformLocations["xform"] = glGetUniformLocation(programId, "xform");
    uniformLocations["swap_colors"] = glGetUniformLocation(programId, "swap_colors");
    uniformLocations["texelSize"] = glGetUniformLocation(programId, "texelSize");
    if (graded)
        locateGrade();
}
