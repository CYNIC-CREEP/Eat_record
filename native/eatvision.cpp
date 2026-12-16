#include <jni.h>
#include <android/bitmap.h>
#ifdef EATVISION_QA
#include <android/log.h>
#define TRACE(...) __android_log_print(ANDROID_LOG_INFO,"EatVisionQA",__VA_ARGS__)
#else
#define TRACE(...) ((void)0)
#endif
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>
#include <algorithm>
#include <cmath>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "focused_cutout.hpp"
#include "cutout_sampling.hpp"
#include "cutout_prompt.hpp"
#include "held_food.hpp"

namespace {
std::mutex lock;
std::shared_ptr<MNN::Interpreter> net;
MNN::Session* session = nullptr;
int inputSize = 320;
bool isnet = false;
bool focusedRefinement = false;
void release() { if (net && session) net->releaseSession(session); session = nullptr; net.reset(); }

// Each stage owns one session, and the encoder is destroyed before the decoder
// is created. No full-resolution camera bitmap reaches this layer.
struct Stage {
    std::unique_ptr<MNN::Interpreter> graph;
    MNN::Session* run = nullptr;
    explicit Stage(const char* path) : graph(MNN::Interpreter::createFromFile(path)) {
        if (!graph) return;
        graph->setSessionMode(MNN::Interpreter::Session_Release);
        graph->setSessionHint(MNN::Interpreter::WINOGRAD_MEMORY_LEVEL, 0);
        MNN::ScheduleConfig config; config.type=MNN_FORWARD_CPU; config.numThread=2;
        MNN::BackendConfig backend; backend.precision=MNN::BackendConfig::Precision_Low;
        backend.memory=MNN::BackendConfig::Memory_Low; config.backendConfig=&backend;
        run=graph->createSession(config);
        if (run) graph->releaseModel();
    }
    ~Stage() { if (graph && run) graph->releaseSession(run); }
    bool put(const char* name, const std::vector<float>& values) {
        if (!run) return false;
        auto* tensor=graph->getSessionInput(run,name);
        if (!tensor) return false;
        MNN::Tensor host(tensor,MNN::Tensor::CAFFE);
        // Device tensors can be NC4HW4 padded (RGB=4, three masks=4).
        // Compare the unpadded host shape, not device allocation size.
        if(host.elementSize()!=static_cast<int>(values.size())){TRACE("input %s shape %d expected %d",name,host.elementSize(),int(values.size()));return false;}
        std::copy(values.begin(),values.end(),host.host<float>());
        tensor->copyFromHostTensor(&host); return true;
    }
    std::vector<float> get(const char* name, int expected) {
        if (!run) return {};
        auto* tensor=graph->getSessionOutput(run,name);
        if (!tensor) return {};
        MNN::Tensor host(tensor,MNN::Tensor::CAFFE);
        if(host.elementSize()!=expected){TRACE("output %s shape %d expected %d",name,host.elementSize(),expected);return {};}
        tensor->copyToHostTensor(&host);
        return std::vector<float>(host.host<float>(),host.host<float>()+expected);
    }
};
jobject alphaBitmap(JNIEnv* env, const std::vector<jint>& colors, int w, int h) {
    jintArray array=env->NewIntArray(w*h); if (!array) return nullptr;
    env->SetIntArrayRegion(array,0,w*h,colors.data());
    jclass cls=env->FindClass("android/graphics/Bitmap");
    jclass config=env->FindClass("android/graphics/Bitmap$Config");
    jobject format=env->GetStaticObjectField(config,env->GetStaticFieldID(config,"ARGB_8888","Landroid/graphics/Bitmap$Config;"));
    return env->CallStaticObjectMethod(cls,env->GetStaticMethodID(cls,"createBitmap","([IIILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;"),array,w,h,format);
}

bool putPrompt(Stage& stage, const std::vector<float>& box, const eatvision::InteriorPoint* point = nullptr) {
    std::vector<float> coordinates{box[0], box[1], box[2], box[3], 0, 0};
    std::vector<float> types(15, 0.f);
    types[2] = types[8] = 1.f;
    if (point != nullptr) {
        coordinates[4] = point->x;
        coordinates[5] = point->y;
        types[11] = 1.f;
    } else {
        types[14] = 1.f;
    }
    return stage.put("points", coordinates) && stage.put("point_types", types);
}

bool putCenterPoint(Stage& stage, const eatvision::InteriorPoint& point) {
    std::vector<float> types(15, 0.f);
    types[1] = types[9] = types[14] = 1.f;
    return stage.put("points", {point.x, point.y, 0, 0, 0, 0}) && stage.put("point_types", types);
}

std::vector<float> resizedMask(const float* values) {
    std::vector<float> alpha(512 * 512);
    for (int y = 0; y < 512; y++) {
        for (int x = 0; x < 512; x++) {
            const float fx = std::max(0.f, std::min(255.f, (x + .5f) * .5f - .5f));
            const float fy = std::max(0.f, std::min(255.f, (y + .5f) * .5f - .5f));
            const int x0 = int(fx), y0 = int(fy);
            const int x1 = std::min(255, x0 + 1), y1 = std::min(255, y0 + 1);
            const float dx = fx - x0, dy = fy - y0;
            const float value = (values[y0*256+x0]*(1-dx)+values[y0*256+x1]*dx)*(1-dy)
                    + (values[y1*256+x0]*(1-dx)+values[y1*256+x1]*dx)*dy;
            alpha[y*512+x] = std::isfinite(value) ? std::max(0.f, std::min(1.f, value + .5f)) : 0.f;
        }
    }
    return alpha;
}

jobject maskBitmap(JNIEnv* env, const std::vector<float>& alpha) {
    std::vector<jint> colors(alpha.size());
    for (size_t index = 0; index < alpha.size(); index++) {
        colors[index] = static_cast<jint>((static_cast<uint32_t>(alpha[index] * 255) << 24) | 0x00ffffff);
    }
    return alphaBitmap(env, colors, 512, 512);
}

std::vector<float> selectionMask(const float* values, const std::array<float,4>& crop) {
    std::vector<float> alpha(512*512,0.f);
    for(int y=0;y<512;y++)for(int x=0;x<512;x++) {
        const float px=(x+.5f)/512,py=(y+.5f)/512;
        if(px<crop[0]||px>crop[2]||py<crop[1]||py>crop[3])continue;
        const float fx=std::max(0.f,std::min(255.f,(px-crop[0])/(crop[2]-crop[0])*256-.5f));
        const float fy=std::max(0.f,std::min(255.f,(py-crop[1])/(crop[3]-crop[1])*256-.5f));
        const int x0=int(fx),y0=int(fy),x1=std::min(255,x0+1),y1=std::min(255,y0+1);
        const float dx=fx-x0,dy=fy-y0;
        const float value=(values[y0*256+x0]*(1-dx)+values[y0*256+x1]*dx)*(1-dy)
                +(values[y1*256+x0]*(1-dx)+values[y1*256+x1]*dx)*dy;
        alpha[y*512+x]=std::isfinite(value)?std::max(0.f,std::min(1.f,value+.5f)):0.f;
    }
    return alpha;
}
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_eatrecord_app_FoodCutoutEngine_loadCutoutModel(
        JNIEnv* env, jclass, jstring path, jint mode) {
    std::lock_guard<std::mutex> guard(lock);
    try {
    release();
    const char* chars = env->GetStringUTFChars(path, nullptr);
    net.reset(MNN::Interpreter::createFromFile(chars));
    env->ReleaseStringUTFChars(path, chars);
    if (!net) return JNI_FALSE;
    // Avoid allocating a session at an unadapted source resolution, and release
    // the serialized graph after preparing the one inference we will execute.
    net->setSessionMode(MNN::Interpreter::Session_Release);
    net->setSessionMode(MNN::Interpreter::Session_Resize_Defer);
    net->setSessionHint(MNN::Interpreter::WINOGRAD_MEMORY_LEVEL, 0);
    MNN::ScheduleConfig config;
    config.type = MNN_FORWARD_CPU; config.numThread = 2;
    MNN::BackendConfig backend;
    backend.precision = MNN::BackendConfig::Precision_Low;
    backend.memory = MNN::BackendConfig::Memory_Low;
    config.backendConfig = &backend;
    session = net->createSession(config);
    if (!session) { release(); return JNI_FALSE; }
    isnet = mode != 0;
    inputSize = isnet ? 512 : 320;
    net->resizeTensor(net->getSessionInput(session, nullptr), {1, 3, inputSize, inputSize});
    net->resizeSession(session);
    net->releaseModel();
    return JNI_TRUE;
    } catch (...) { release(); return JNI_FALSE; }
}

extern "C" JNIEXPORT jobject JNICALL Java_com_eatrecord_app_FoodCutoutEngine_cutoutFood(
        JNIEnv* env, jclass, jobject bitmap, jbooleanArray heldSubject) {
    std::lock_guard<std::mutex> guard(lock);
    bool pixelsLocked = false;
    try {
    if (!net || !session) return nullptr;
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != 0 || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return nullptr;
    void* raw = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &raw) != 0) return nullptr;
    pixelsLocked = true;
    std::vector<float> input(3 * inputSize * inputSize);
    const float mean[] = {.485f, .456f, .406f}, stddev[] = {.229f, .224f, .225f};
    auto* pixels = static_cast<uint8_t*>(raw);
    float maxValue = 1;
    if(isnet&&(info.width>static_cast<uint32_t>(inputSize)||info.height>static_cast<uint32_t>(inputSize))) {
        // Downsampling must integrate the full filter footprint. Four-point
        // sampling aliases fine tray texture into false confident foreground.
        // Keep the independently validated tiny-model preprocessing unchanged.
        auto rgb=eatvision::antialiasedRgb(pixels,int(info.width),int(info.height),int(info.stride),inputSize);
        for(int i=0;i<inputSize*inputSize;i++)for(int c=0;c<3;c++){
            float value=rgb[i*3+c];input[c*inputSize*inputSize+i]=value;maxValue=std::max(maxValue,value);
        }
    } else for (int y = 0; y < inputSize; y++) for (int x = 0; x < inputSize; x++) {
        float fx = (x + .5f) * info.width / inputSize - .5f, fy = (y + .5f) * info.height / inputSize - .5f;
        fx = std::max(0.f, std::min(fx, static_cast<float>(info.width - 1)));
        fy = std::max(0.f, std::min(fy, static_cast<float>(info.height - 1)));
        int x0 = static_cast<int>(fx), y0 = static_cast<int>(fy), x1 = std::min(x0 + 1, static_cast<int>(info.width - 1)), y1 = std::min(y0 + 1, static_cast<int>(info.height - 1));
        float dx = fx - x0, dy = fy - y0;
        for (int c = 0; c < 3; c++) {
            float a = pixels[y0 * info.stride + x0 * 4 + c] * (1-dx) + pixels[y0 * info.stride + x1 * 4 + c] * dx;
            float b = pixels[y1 * info.stride + x0 * 4 + c] * (1-dx) + pixels[y1 * info.stride + x1 * 4 + c] * dx;
            float value = a * (1-dy) + b * dy;
            input[c * inputSize * inputSize + y * inputSize + x] = value;
            maxValue = std::max(maxValue, value);
        }
    }
    const int size = inputSize * inputSize;
    std::vector<eatvision::Cue> cues(size);
    for (int i = 0; i < size; ++i)
        cues[i] = eatvision::foodCue(int(input[i]+.5f), int(input[size+i]+.5f), int(input[2*size+i]+.5f));
    // rembg / author preprocessing normalizes the resized RGB image. IS-Net
    // uses mean=.5, std=1; U2NetP uses ImageNet normalization.
    for (int c = 0; c < 3; c++) for (int i = 0; i < inputSize * inputSize; i++) {
        float& value = input[c * inputSize * inputSize + i];
        value = isnet ? value / maxValue - .5f : (value / maxValue - mean[c]) / stddev[c];
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    pixelsLocked = false;
    TRACE("saliency input %u x %u side %d antialias %d",info.width,info.height,inputSize,
        isnet&&(info.width>static_cast<uint32_t>(inputSize)||info.height>static_cast<uint32_t>(inputSize)));
    auto* tensor = net->getSessionInput(session, nullptr);
    MNN::Tensor host(tensor, MNN::Tensor::CAFFE);
    std::copy(input.begin(), input.end(), host.host<float>());
    tensor->copyFromHostTensor(&host);
    if (net->runSession(session) != MNN::NO_ERROR) return nullptr;
    // Pick the validated primary mask, never an auxiliary feature / side output.
    auto* output = net->getSessionOutput(session, isnet ? "output_image" : "1959");
    if (!output) return nullptr;
    MNN::Tensor mask(output, MNN::Tensor::CAFFE);
    output->copyToHostTensor(&mask);
    const int w = mask.width(), h = mask.height();
    const float* values = mask.host<float>();
    if (!values || w <= 0 || h <= 0) return nullptr;
    const auto extrema = std::minmax_element(values, values + w*h);
    float lo = *extrema.first, span = *extrema.second - lo;
    if (!std::isfinite(span) || span < .0001f) return nullptr;
    std::vector<uint8_t> alpha(w*h);
    for (int i = 0; i < w*h; ++i)
        alpha[i] = uint8_t(std::clamp((values[i] - lo) / span * 255, 0.f, 255.f));
    if (w == inputSize && h == inputSize && heldSubject && env->GetArrayLength(heldSubject) == 1) {
        auto core = eatvision::heldSubject(cues, alpha, w, int(info.width), int(info.height));
        if (!core.empty()) {
            const jboolean found = JNI_TRUE;
            env->SetBooleanArrayRegion(heldSubject, 0, 1, &found);
            alpha.swap(core);
        }
    }
    std::vector<jint> colors(w*h);
    for (int i = 0; i < w*h; ++i) colors[i] = (uint32_t(alpha[i]) << 24) | 0x00ffffff;
    return alphaBitmap(env,colors,w,h);
    } catch (...) { if (pixelsLocked) AndroidBitmap_unlockPixels(env, bitmap); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL Java_com_eatrecord_app_FoodCutoutEngine_releaseCutoutModel(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> guard(lock); release();
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_eatrecord_app_FoodCutoutEngine_usedFocusedRefinement(JNIEnv*,jclass) {
    std::lock_guard<std::mutex> guard(lock);return focusedRefinement?JNI_TRUE:JNI_FALSE;
}

static jobject refineFoodImpl(JNIEnv* env,jobject bitmap,jobject baseline,jstring encoderPath,jstring decoderPath,
                              const std::array<float,4>* requestedBox, bool heldSubject = false) {
    std::lock_guard<std::mutex> guard(lock);
    release();
    focusedRefinement=false;
    void* raw=nullptr; void* maskRaw=nullptr;
    bool imageLocked=false,maskLocked=false;
    try {
        AndroidBitmapInfo info{},maskInfo{};
        if (AndroidBitmap_getInfo(env,bitmap,&info)!=0 || AndroidBitmap_getInfo(env,baseline,&maskInfo)!=0 ||
            info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 || maskInfo.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            info.width>1024 || info.height>1024 || maskInfo.width!=512 || maskInfo.height!=512) return nullptr;
        if (AndroidBitmap_lockPixels(env,baseline,&maskRaw)!=0) return nullptr;
        maskLocked=true;
        std::vector<float> old(512*512); int count=0,left=512,top=512,right=-1,bottom=-1;
        for (int y=0;y<512;y++) for(int x=0;x<512;x++) {
            float a=static_cast<uint8_t*>(maskRaw)[y*maskInfo.stride+x*4+3]/255.f;
            old[y*512+x]=a;
            if(a>.5f){count++;left=std::min(left,x);right=std::max(right,x);top=std::min(top,y);bottom=std::max(bottom,y);}
        }
        AndroidBitmap_unlockPixels(env,baseline);maskLocked=false;
        TRACE("baseline count %d bounds %d %d %d %d",count,left,top,right,bottom);
        if(requestedBox==nullptr&&(count<512*512/100 || count>512*512*.8)) return nullptr;
        std::array<float,4> crop{0,0,1,1};
        if(requestedBox!=nullptr) {
            const float marginX=((*requestedBox)[2]-(*requestedBox)[0])*.1f;
            const float marginY=((*requestedBox)[3]-(*requestedBox)[1])*.1f;
            crop={std::max(0.f,((*requestedBox)[0]-marginX)/1024),
                  std::max(0.f,((*requestedBox)[1]-marginY)/1024),
                  std::min(1.f,((*requestedBox)[2]+marginX)/1024),
                  std::min(1.f,((*requestedBox)[3]+marginY)/1024)};
        }
        if(AndroidBitmap_lockPixels(env,bitmap,&raw)!=0)return nullptr;
        imageLocked=true;
        std::vector<float> image(3*1024*1024);
        std::vector<unsigned char> lightDetail(512*512,0);
        const float means[]={.485f,.456f,.406f},stds[]={.229f,.224f,.225f};
        auto* bytes=static_cast<uint8_t*>(raw);
        for(int y=0;y<1024;y++)for(int x=0;x<1024;x++) {
            float fx=std::max(0.f,std::min((x+.5f)*info.width/1024-.5f,float(info.width-1)));
            float fy=std::max(0.f,std::min((y+.5f)*info.height/1024-.5f,float(info.height-1)));
            if(requestedBox!=nullptr) {
                fx=std::max(0.f,std::min((crop[0]+(x+.5f)*(crop[2]-crop[0])/1024)*info.width-.5f,float(info.width-1)));
                fy=std::max(0.f,std::min((crop[1]+(y+.5f)*(crop[3]-crop[1])/1024)*info.height-.5f,float(info.height-1)));
            }
            int x0=int(fx),y0=int(fy),x1=std::min(x0+1,int(info.width-1)),y1=std::min(y0+1,int(info.height-1));
            float dx=fx-x0,dy=fy-y0;
            float rgb[3];
            for(int c=0;c<3;c++) {
                float a=bytes[y0*info.stride+x0*4+c]*(1-dx)+bytes[y0*info.stride+x1*4+c]*dx;
                float b=bytes[y1*info.stride+x0*4+c]*(1-dx)+bytes[y1*info.stride+x1*4+c]*dx;
                rgb[c]=a*(1-dy)+b*dy;
                image[c*1024*1024+y*1024+x]=(rgb[c]/255.f-means[c])/stds[c];
            }
            if((x%2)==0&&(y%2)==0)lightDetail[(y/2)*512+x/2]=
                (rgb[0]+rgb[1]+rgb[2])/3.f>170.f&&
                *std::max_element(rgb,rgb+3)-*std::min_element(rgb,rgb+3)<45.f;
        }
        AndroidBitmap_unlockPixels(env,bitmap);imageLocked=false;
        const char* chars=env->GetStringUTFChars(encoderPath,nullptr);if(!chars)return nullptr;
        std::string encoder(chars);env->ReleaseStringUTFChars(encoderPath,chars);
        chars=env->GetStringUTFChars(decoderPath,nullptr);if(!chars)return nullptr;
        std::string decoder(chars);env->ReleaseStringUTFChars(decoderPath,chars);
        std::vector<float> embedding,high0,high1;
        {
            Stage stage(encoder.c_str());
            if(!stage.put("image",image)||stage.graph->runSession(stage.run)!=MNN::NO_ERROR)return nullptr;
            embedding=stage.get("embedding",256*64*64);high0=stage.get("high0",32*256*256);high1=stage.get("high1",64*128*128);
        }
        std::vector<float>().swap(image);
        if(embedding.empty()||high0.empty()||high1.empty())return nullptr;
        TRACE("encoder output ready");
        Stage stage(decoder.c_str());
        if(!stage.put("embedding",embedding)||!stage.put("high0",high0)||!stage.put("high1",high1))return nullptr;
        if(requestedBox!=nullptr) {
            auto point=eatvision::selectionPoint(old,512,*requestedBox);
            point.x=(point.x-crop[0]*1024)/(crop[2]-crop[0]);
            point.y=(point.y-crop[1]*1024)/(crop[3]-crop[1]);
            const std::vector<float> box{
                ((*requestedBox)[0]-crop[0]*1024)/(crop[2]-crop[0]),
                ((*requestedBox)[1]-crop[1]*1024)/(crop[3]-crop[1]),
                ((*requestedBox)[2]-crop[0]*1024)/(crop[2]-crop[0]),
                ((*requestedBox)[3]-crop[1]*1024)/(crop[3]-crop[1])};
            std::vector<float> chosen;
            float bestQuality=-1;
            for(bool guided:{true,false}) {
                if(!stage.put("embedding",embedding)||!stage.put("high0",high0)||!stage.put("high1",high1)
                        ||!putPrompt(stage,box,guided?&point:nullptr)
                        ||stage.graph->runSession(stage.run)!=MNN::NO_ERROR)continue;
                auto masks=stage.get("masks",3*256*256),scores=stage.get("scores",3);
                if(masks.empty()||scores.empty())continue;
                for(int candidate=0;candidate<3;candidate++) {
                    auto alpha=eatvision::selectionCandidate(old,selectionMask(masks.data()+candidate*256*256,crop),512);
                    float quality=eatvision::selectionQuality(old,alpha,512,*requestedBox,scores[candidate]);
                    if(quality>bestQuality){bestQuality=quality;chosen.swap(alpha);}
                }
            }
            if (!chosen.empty() && stage.put("embedding", embedding) && stage.put("high0", high0)
                    && stage.put("high1", high1) && putCenterPoint(stage, point)
                    && stage.graph->runSession(stage.run) == MNN::NO_ERROR) {
                auto masks = stage.get("masks", 3 * 256 * 256);
                auto scores = stage.get("scores", 3);
                std::vector<float> detailed;
                float bestDetail = -1;
                for (int index = 0; index < 3 && !masks.empty() && !scores.empty(); index++) {
                    auto candidate = eatvision::selectionCandidate(old, selectionMask(masks.data() + index * 256 * 256, crop), 512);
                    float quality = eatvision::selectionDetailQuality(chosen, candidate, 512, *requestedBox, scores[index]);
                    if (quality > bestDetail) {
                        bestDetail = quality;
                        detailed.swap(candidate);
                    }
                }
                if (!detailed.empty()) chosen.swap(detailed);
            }
            return chosen.empty()?nullptr:maskBitmap(env,chosen);
        }
        if (heldSubject) {
            // Reuse the encoder with a tight box. Standard expansion restores
            // saliency pixels and could bring the surrounding hands back.
            const std::vector<float> box{left*2.f,top*2.f,(right+1)*2.f,(bottom+1)*2.f};
            if (!putPrompt(stage,box) || stage.graph->runSession(stage.run)!=MNN::NO_ERROR) return nullptr;
            auto masks = stage.get("masks",3*256*256), scores = stage.get("scores",3);
            if (masks.empty() || scores.empty()) return nullptr;
            float best = 0;
            std::vector<float> selected;
            for (int k = 0; k < 3; ++k) {
                auto candidate = resizedMask(masks.data()+k*256*256);
                if (scores[k] > best && eatvision::supportsHeldSubject(old,candidate,scores[k])) {
                    selected.swap(candidate);
                    best = scores[k];
                }
            }
            focusedRefinement = !selected.empty();
            return selected.empty() ? nullptr : maskBitmap(env,selected);
        }
        float best=.7f;std::vector<float> selected;
        std::vector<int> distanceToForeground;
        bool rejectedExpansion = false;
        for(float margin:{.04f,.08f}) {
            // MNN can alias inputs with intermediate workspace. Restore every
            // feature tensor for each prompt, not only the changed box.
            if(!stage.put("embedding",embedding)||!stage.put("high0",high0)||!stage.put("high1",high1))return nullptr;
            std::vector<float> box={std::max(0.f,left*2-margin*1024),std::max(0.f,top*2-margin*1024),
                std::min(1023.f,(right+1)*2+margin*1024),std::min(1023.f,(bottom+1)*2+margin*1024)};
            if(!putPrompt(stage,box)||stage.graph->runSession(stage.run)!=MNN::NO_ERROR)continue;
            auto masks=stage.get("masks",3*256*256),scores=stage.get("scores",3);
            if(masks.empty()||scores.empty())continue;
            for(int candidate=0;candidate<3;candidate++) {
                if(!std::isfinite(scores[candidate])||scores[candidate]<best){TRACE("candidate %.2f %d score %.3f rejected",margin,candidate,scores[candidate]);continue;}
                std::vector<float> alpha(512*512);int area=0,covered=0;
                const float* values=masks.data()+candidate*256*256;
                for(int y=0;y<512;y++)for(int x=0;x<512;x++) {
                    float fx=std::max(0.f,std::min(255.f,(x+.5f)*.5f-.5f)),fy=std::max(0.f,std::min(255.f,(y+.5f)*.5f-.5f));
                    int x0=int(fx),y0=int(fy),x1=std::min(255,x0+1),y1=std::min(255,y0+1);float dx=fx-x0,dy=fy-y0;
                    float v=(values[y0*256+x0]*(1-dx)+values[y0*256+x1]*dx)*(1-dy)+(values[y1*256+x0]*(1-dx)+values[y1*256+x1]*dx)*dy;
                    if(!std::isfinite(v))v=-80;
                    alpha[y*512+x]=std::max(0.f,std::min(1.f,v+.5f));
                    if(v>0){area++;if(old[y*512+x]>.5f)covered++;}
                }
                float ratio=float(area)/count;
                TRACE("candidate %.2f %d score %.3f coverage %.4f area %.4f",margin,candidate,scores[candidate],float(covered)/count,ratio);
                if(float(covered)/count<.94f||ratio<1.12f||ratio>2.3f||area>512*512*.85)continue;
                if (distanceToForeground.empty()) distanceToForeground = eatvision::foregroundDistances(old, 512);
                if (!eatvision::expansionStaysNearForeground(distanceToForeground, alpha, count)) {
                    rejectedExpansion = true;
                    continue;
                }
                best=scores[candidate];selected.swap(alpha);
            }
        }
        std::vector<float> correction;
        float correctionScore=.85f;
        for(float margin:{0.f,.04f}) {
            std::array<float,4> bounds{std::max(0.f,left*2-margin*1024),std::max(0.f,top*2-margin*1024),
                    std::min(1023.f,(right+1)*2+margin*1024),std::min(1023.f,(bottom+1)*2+margin*1024)};
            auto point=eatvision::interiorPoint(old,512,bounds);
            std::vector<float> box(bounds.begin(),bounds.end());
            if(!stage.put("embedding",embedding)||!stage.put("high0",high0)||!stage.put("high1",high1)
                    ||!putPrompt(stage,box,&point)||stage.graph->runSession(stage.run)!=MNN::NO_ERROR)continue;
            auto masks=stage.get("masks",3*256*256),scores=stage.get("scores",3);
            if(masks.empty()||scores.empty())continue;
            for(int candidate=0;candidate<3;candidate++) {
                if(scores[candidate]<correctionScore)continue;
                auto alpha=resizedMask(masks.data()+candidate*256*256);
                auto adjusted=eatvision::correctedCandidate(old,alpha,scores[candidate]);
                if(!adjusted.empty()){correctionScore=scores[candidate];correction.swap(adjusted);}
            }
        }
        if(!correction.empty()) {
            focusedRefinement=true;
            return maskBitmap(env,correction);
        }
        if (selected.empty() && rejectedExpansion) {
            // Retry with the same image features and the original tight bounds.
            const std::vector<float> box{float(left * 2), float(top * 2),
                    float(std::min(1023, (right + 1) * 2)), float(std::min(1023, (bottom + 1) * 2))};
            if (stage.put("embedding", embedding) && stage.put("high0", high0) && stage.put("high1", high1)
                    && putPrompt(stage, box) && stage.graph->runSession(stage.run) == MNN::NO_ERROR) {
                auto masks = stage.get("masks", 3 * 256 * 256);
                auto scores = stage.get("scores", 3);
                if (!masks.empty() && !scores.empty()) {
                    std::vector<float> trimmed;
                    float trimScore = .90f;
                    for (int candidate = 0; candidate < 3; candidate++) {
                        if (scores[candidate] < trimScore) continue;
                        auto alpha = resizedMask(masks.data() + candidate * 256 * 256);
                        if (eatvision::isConservativeTrim(old, alpha, scores[candidate])) {
                            trimScore = scores[candidate];
                            trimmed.swap(alpha);
                        }
                    }
                    if (!trimmed.empty()) {
                        focusedRefinement = true;
                        return maskBitmap(env, trimmed);
                    }
                }
            }
        }
        if(selected.empty()) {
            auto subject=eatvision::focusedSubject(old,512);
            if(subject.count==0)return nullptr;
            // A separate, stricter correction path. The normal whole-meal
            // expansion rules above remain unchanged for established cutouts.
            if(!stage.put("embedding",embedding)||!stage.put("high0",high0)||!stage.put("high1",high1))return nullptr;
            std::vector<float> box={float(subject.left*2),float(subject.top*2),
                float(std::min(1023,(subject.right+1)*2)),float(std::min(1023,(subject.bottom+1)*2))};
            if(!putPrompt(stage,box)||stage.graph->runSession(stage.run)!=MNN::NO_ERROR)return nullptr;
            auto masks=stage.get("masks",3*256*256),scores=stage.get("scores",3);
            if(masks.empty()||scores.empty())return nullptr;
            float focusBest=.85f;
            for(int candidate=0;candidate<3;candidate++) {
                if(!std::isfinite(scores[candidate])||scores[candidate]<focusBest)continue;
                std::vector<float> alpha(512*512);const float* values=masks.data()+candidate*256*256;
                for(int y=0;y<512;y++)for(int x=0;x<512;x++) {
                    float fx=std::max(0.f,std::min(255.f,(x+.5f)*.5f-.5f)),fy=std::max(0.f,std::min(255.f,(y+.5f)*.5f-.5f));
                    int x0=int(fx),y0=int(fy),x1=std::min(255,x0+1),y1=std::min(255,y0+1);float dx=fx-x0,dy=fy-y0;
                    float v=(values[y0*256+x0]*(1-dx)+values[y0*256+x1]*dx)*(1-dy)+(values[y1*256+x0]*(1-dx)+values[y1*256+x1]*dx)*dy;
                    alpha[y*512+x]=std::isfinite(v)?std::max(0.f,std::min(1.f,v+.5f)):0.f;
                }
                auto focused=eatvision::focusedCandidate(old,alpha,lightDetail,subject,512,scores[candidate]);
                TRACE("focus candidate %d score %.3f core %d accepted %d",candidate,scores[candidate],subject.count,!focused.empty());
                if(!focused.empty()){focusBest=scores[candidate];selected.swap(focused);}
            }
            if(selected.empty())return nullptr;
            focusedRefinement=true;
            std::vector<jint> colors(512*512);
            for(int i=0;i<512*512;i++)colors[i]=(int(selected[i]*255)<<24)|0x00ffffff;
            return alphaBitmap(env,colors,512,512);
        }
        // Suppress sparse added background texture. Original saliency foreground
        // is restored afterwards, so fine food/utensil details are never eroded.
        std::vector<uint8_t> solid(512*512,0),visited(512*512,0);
        for(int y=0;y<512;y++)for(int x=0;x<512;x++) {
            int countNear=0,totalNear=0;
            for(int dy=-2;dy<=2;dy++)for(int dx=-2;dx<=2;dx++) {
                int nx=x+dx,ny=y+dy;if(nx<0||nx>=512||ny<0||ny>=512)continue;
                totalNear++;if(selected[ny*512+nx]>.5f)countNear++;
            }
            solid[y*512+x]=countNear*2>=totalNear;
        }
        std::vector<int> queue;queue.reserve(512*512);
        for(int seed=0;seed<512*512;seed++)if(solid[seed]&&!visited[seed]) {
            queue.clear();queue.push_back(seed);visited[seed]=1;int supported=0;
            for(size_t head=0;head<queue.size();head++) {
                int at=queue[head],x=at%512,y=at/512;if(old[at]>.5f)supported++;
                for(int next:{x>0?at-1:-1,x<511?at+1:-1,y>0?at-512:-1,y<511?at+512:-1})
                    if(next>=0&&solid[next]&&!visited[next]){visited[next]=1;queue.push_back(next);}
            }
            if(supported<16)for(int at:queue)solid[at]=0;
        }
        std::vector<jint> colors(512*512);
        for(int i=0;i<512*512;i++)colors[i]=(int(std::max(solid[i]?selected[i]:0.f,old[i])*255)<<24)|0x00ffffff;
        return alphaBitmap(env,colors,512,512);
    }catch(...){if(imageLocked)AndroidBitmap_unlockPixels(env,bitmap);if(maskLocked)AndroidBitmap_unlockPixels(env,baseline);return nullptr;}
}

extern "C" JNIEXPORT jobject JNICALL Java_com_eatrecord_app_FoodCutoutEngine_refineFood(
        JNIEnv* env,jclass,jobject bitmap,jobject baseline,jstring encoderPath,jstring decoderPath,jboolean heldSubject) {
    return refineFoodImpl(env,bitmap,baseline,encoderPath,decoderPath,nullptr,heldSubject == JNI_TRUE);
}

extern "C" JNIEXPORT jobject JNICALL Java_com_eatrecord_app_FoodCutoutEngine_selectFood(
        JNIEnv* env,jclass,jobject bitmap,jobject baseline,jstring encoderPath,jstring decoderPath,
        jfloat left,jfloat top,jfloat right,jfloat bottom) {
    if(!std::isfinite(left)||!std::isfinite(top)||!std::isfinite(right)||!std::isfinite(bottom)
            ||left<0||top<0||right>1||bottom>1||right-left<.02f||bottom-top<.02f)return nullptr;
    std::array<float,4> box{left*1024,top*1024,std::min(1023.f,right*1024),std::min(1023.f,bottom*1024)};
    return refineFoodImpl(env,bitmap,baseline,encoderPath,decoderPath,&box);
}
