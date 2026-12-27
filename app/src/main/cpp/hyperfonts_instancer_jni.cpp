#include <jni.h>
#include <hb.h>
#include <hb-ot.h>
#include <hb-subset.h>

#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <sys/stat.h>

namespace {

template <typename T, void (*Destroy)(T*)>
class HbGuard {
public:
    explicit HbGuard(T* value = nullptr) : value_(value) {}
    ~HbGuard() { reset(); }
    HbGuard(const HbGuard&) = delete;
    HbGuard& operator=(const HbGuard&) = delete;

    void reset(T* value = nullptr) {
        if (value_ != nullptr) Destroy(value_);
        value_ = value;
    }
    T* get() const { return value_; }
    explicit operator bool() const { return value_ != nullptr; }

private:
    T* value_;
};

using BlobPtr = HbGuard<hb_blob_t, hb_blob_destroy>;
using FacePtr = HbGuard<hb_face_t, hb_face_destroy>;
using SubsetInputPtr = HbGuard<hb_subset_input_t, hb_subset_input_destroy>;

class Utf8Chars {
public:
    Utf8Chars(JNIEnv* env, jstring value) : env_(env), str_(value) {
        if (env_ != nullptr && str_ != nullptr) {
            data_ = env_->GetStringUTFChars(str_, nullptr);
        }
    }
    ~Utf8Chars() { release(); }
    Utf8Chars(const Utf8Chars&) = delete;
    Utf8Chars& operator=(const Utf8Chars&) = delete;

    void release() {
        if (data_ != nullptr) {
            env_->ReleaseStringUTFChars(str_, data_);
            data_ = nullptr;
        }
    }
    const char* data() const { return data_; }
    bool ok() const { return data_ != nullptr; }

private:
    JNIEnv* env_;
    jstring str_;
    const char* data_ = nullptr;
};

class FloatArrayElements {
public:
    FloatArrayElements(JNIEnv* env, jfloatArray array) : env_(env), array_(array) {
        if (env_ != nullptr && array_ != nullptr) {
            data_ = env_->GetFloatArrayElements(array_, nullptr);
        }
    }
    ~FloatArrayElements() {
        if (data_ != nullptr) {
            env_->ReleaseFloatArrayElements(array_, data_, JNI_ABORT);
        }
    }
    FloatArrayElements(const FloatArrayElements&) = delete;
    FloatArrayElements& operator=(const FloatArrayElements&) = delete;

    const jfloat* data() const { return data_; }
    bool ok() const { return data_ != nullptr; }

private:
    JNIEnv* env_;
    jfloatArray array_;
    jfloat* data_ = nullptr;
};

constexpr hb_tag_t kVariationTables[] = {
        HB_TAG('f', 'v', 'a', 'r'),
        HB_TAG('a', 'v', 'a', 'r'),
        HB_TAG('g', 'v', 'a', 'r'),
        HB_TAG('H', 'V', 'A', 'R'),
        HB_TAG('V', 'V', 'A', 'R'),
        HB_TAG('M', 'V', 'A', 'R'),
        HB_TAG('c', 'v', 'a', 'r'),
        HB_TAG('G', 'V', 'A', 'R'),
};

std::string tagToString(hb_tag_t tag) {
    char chars[5] = {
            static_cast<char>((tag >> 24) & 0xFF),
            static_cast<char>((tag >> 16) & 0xFF),
            static_cast<char>((tag >> 8) & 0xFF),
            static_cast<char>(tag & 0xFF),
            '\0',
    };
    return std::string(chars);
}

bool sameFile(const std::string& lhs, const std::string& rhs) {
    if (lhs == rhs) return true;
    struct stat lhsStat {};
    struct stat rhsStat {};
    if (::stat(lhs.c_str(), &lhsStat) == 0 && ::stat(rhs.c_str(), &rhsStat) == 0) {
        return lhsStat.st_dev == rhsStat.st_dev && lhsStat.st_ino == rhsStat.st_ino;
    }
    return false;
}

std::string floatToString(float value) {
    char buffer[64];
    std::snprintf(buffer, sizeof(buffer), "%.4f", static_cast<double>(value));
    return std::string(buffer);
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_hyper_fonts_instancer_NativeFontInstancer_nativeInstantiate(
        JNIEnv* env,
        jclass,
        jstring jInputPath,
        jstring jOutputPath,
        jint faceIndex,
        jobjectArray jAxisTags,
        jfloatArray jAxisValues) {
    if (env == nullptr) return nullptr;

    std::string error;
    std::string tempPath;
    try {
        do {
            if (jInputPath == nullptr || jOutputPath == nullptr ||
                jAxisTags == nullptr || jAxisValues == nullptr) {
                error = "静态化参数不完整：路径、轴标签或轴值为空";
                break;
            }

            std::string inputPath;
            std::string outputPath;
            {
                Utf8Chars inputChars(env, jInputPath);
                Utf8Chars outputChars(env, jOutputPath);
                if (!inputChars.ok() || !outputChars.ok()) {
                    error = "无法读取输入或输出路径字符串";
                    break;
                }
                inputPath.assign(inputChars.data());
                outputPath.assign(outputChars.data());
            }
            if (inputPath.empty() || outputPath.empty()) {
                error = "输入或输出路径为空";
                break;
            }
            if (sameFile(inputPath, outputPath)) {
                error = "输出路径不能与输入字体相同";
                break;
            }
            if (faceIndex < 0) {
                error = "字体索引不能为负数";
                break;
            }

            const jsize tagCount = env->GetArrayLength(jAxisTags);
            if (tagCount != env->GetArrayLength(jAxisValues)) {
                error = "可变轴标签数量与轴值数量不一致";
                break;
            }

            BlobPtr blob(hb_blob_create_from_file_or_fail(inputPath.c_str()));
            if (!blob) {
                error = "无法读取输入字体文件：" + inputPath;
                break;
            }
            const unsigned int faceCount = hb_face_count(blob.get());
            if (static_cast<unsigned int>(faceIndex) >= faceCount) {
                error = "字体索引超出范围：" + std::to_string(faceIndex) +
                        "（可用索引 0.." + std::to_string(faceCount > 0 ? faceCount - 1 : 0) + "）";
                break;
            }

            FacePtr face(hb_face_create(blob.get(), static_cast<unsigned int>(faceIndex)));
            if (!face) {
                error = "无法创建 HarfBuzz 字体对象";
                break;
            }
            if (!hb_ot_var_has_data(face.get()) || hb_ot_var_get_axis_count(face.get()) == 0) {
                error = "输入字体不含可变轴数据，无法进行静态化";
                break;
            }

            SubsetInputPtr subsetInput(hb_subset_input_create_or_fail());
            if (!subsetInput) {
                error = "无法创建 HarfBuzz subset 输入对象";
                break;
            }
            hb_subset_input_keep_everything(subsetInput.get());

            // keep_everything() clears drop_tables but keeps the default
            // passthrough (no_subset_tables) set. Variation tables must never be
            // passed through verbatim: they must be subset/instanced (and then
            // dropped automatically once every axis is pinned).
            hb_set_t* noSubsetTables = hb_subset_input_set(
                    subsetInput.get(), HB_SUBSET_SETS_NO_SUBSET_TABLE_TAG);
            hb_set_t* dropTables = hb_subset_input_set(
                    subsetInput.get(), HB_SUBSET_SETS_DROP_TABLE_TAG);
            for (hb_tag_t tag : kVariationTables) {
                if (noSubsetTables != nullptr) hb_set_del(noSubsetTables, tag);
                if (dropTables != nullptr) hb_set_del(dropTables, tag);
            }

            if (!hb_subset_input_pin_all_axes_to_default(subsetInput.get(), face.get())) {
                error = "无法将所有可变轴锁定到默认值";
                break;
            }

            FloatArrayElements values(env, jAxisValues);
            if (!values.ok()) {
                error = "无法读取可变轴值数组";
                break;
            }
            for (jsize i = 0; i < tagCount; ++i) {
                jstring jTag = static_cast<jstring>(env->GetObjectArrayElement(jAxisTags, i));
                if (jTag == nullptr) {
                    error = "可变轴标签数组包含空元素";
                    break;
                }
                std::string tagText;
                {
                    Utf8Chars tagChars(env, jTag);
                    if (tagChars.ok()) tagText.assign(tagChars.data());
                }
                env->DeleteLocalRef(jTag);
                if (tagText.size() != 4) {
                    error = "可变轴标签必须为 4 个字符：" + tagText;
                    break;
                }
                const hb_tag_t tag = HB_TAG(tagText[0], tagText[1], tagText[2], tagText[3]);
                hb_ot_var_axis_info_t axisInfo {};
                if (!hb_ot_var_find_axis_info(face.get(), tag, &axisInfo)) {
                    error = "输入字体中不存在可变轴：" + tagText;
                    break;
                }
                const float value = values.data()[i];
                if (!std::isfinite(value) ||
                    value < axisInfo.min_value || value > axisInfo.max_value) {
                    error = "可变轴 " + tagText + " 的值无效或超出范围 [" +
                            floatToString(axisInfo.min_value) + ", " +
                            floatToString(axisInfo.max_value) + "]：" +
                            floatToString(value);
                    break;
                }
                if (!hb_subset_input_pin_axis_location(
                        subsetInput.get(), face.get(), tag, value)) {
                    error = "无法将可变轴 " + tagText + " 固定到指定位置";
                    break;
                }
            }
            if (!error.empty()) break;

            FacePtr subsetFace(hb_subset_or_fail(face.get(), subsetInput.get()));
            if (!subsetFace) {
                error = "HarfBuzz 静态化失败（hb_subset_or_fail 返回空）";
                break;
            }
            if (hb_ot_var_has_data(subsetFace.get()) ||
                hb_ot_var_get_axis_count(subsetFace.get()) != 0) {
                error = "静态化结果仍包含可变字体数据";
                break;
            }
            for (hb_tag_t tag : kVariationTables) {
                BlobPtr table(hb_face_reference_table(subsetFace.get(), tag));
                if (table && hb_blob_get_length(table.get()) > 0) {
                    error = "静态化结果仍残留可变表：" + tagToString(tag);
                    break;
                }
            }
            if (!error.empty()) break;

            BlobPtr result(hb_face_reference_blob(subsetFace.get()));
            if (!result) {
                error = "无法序列化静态化后的字体";
                break;
            }
            const unsigned int length = hb_blob_get_length(result.get());
            const char* bytes = hb_blob_get_data(result.get(), nullptr);
            if (length == 0 || bytes == nullptr) {
                error = "静态化后的字体数据为空";
                break;
            }

            tempPath = outputPath + ".tmp";
            if (sameFile(inputPath, tempPath)) {
                tempPath.clear();
                error = "临时文件路径与输入字体冲突";
                break;
            }
            {
                std::ofstream output(tempPath, std::ios::binary | std::ios::trunc);
                if (!output.is_open()) {
                    error = "无法创建临时输出文件：" + tempPath;
                    tempPath.clear();
                    break;
                }
                output.write(bytes, static_cast<std::streamsize>(length));
                output.flush();
                if (!output.good()) {
                    output.close();
                    std::remove(tempPath.c_str());
                    tempPath.clear();
                    error = "写入临时输出文件失败";
                    break;
                }
                output.close();
                if (output.fail()) {
                    std::remove(tempPath.c_str());
                    tempPath.clear();
                    error = "关闭临时输出文件失败";
                    break;
                }
            }
            if (std::rename(tempPath.c_str(), outputPath.c_str()) != 0) {
                std::remove(tempPath.c_str());
                tempPath.clear();
                error = "无法将临时文件替换为输出文件：" + outputPath;
                break;
            }
            tempPath.clear();
        } while (false);
    } catch (const std::exception& ex) {
        if (!tempPath.empty()) std::remove(tempPath.c_str());
        error = std::string("静态化过程发生异常：") + ex.what();
    } catch (...) {
        if (!tempPath.empty()) std::remove(tempPath.c_str());
        error = "静态化过程发生未知异常";
    }

    if (error.empty()) return nullptr;
    return env->NewStringUTF(error.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_hyper_fonts_instancer_NativeFontInstancer_nativeHarfBuzzVersion(JNIEnv* env, jclass) {
    if (env == nullptr) return nullptr;
    return env->NewStringUTF(hb_version_string());
}
