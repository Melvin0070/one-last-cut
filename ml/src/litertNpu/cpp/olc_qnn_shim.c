// LiteRT 2.5.0's Java Interpreter takes no external delegate and reports no node counts. This goes through the C
// API that libLiteRt.so exports: it attaches one delegate made by the TFLite external-delegate plugin entry points,
// and counts the plan before and after that delegate with two delegates of its own that replace nothing.
//
// The declarations below mirror tflite/core/c/c_api.h, c_api_opaque.h, common.h and
// delegates/external/external_delegate_interface.h. Every runtime type is used only through a pointer.
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct TfLiteModel TfLiteModel;
typedef struct TfLiteInterpreterOptions TfLiteInterpreterOptions;
typedef struct TfLiteInterpreter TfLiteInterpreter;
typedef struct TfLiteTensor TfLiteTensor;
typedef struct TfLiteOpaqueDelegate TfLiteOpaqueDelegate;
typedef struct TfLiteOpaqueContext TfLiteOpaqueContext;
typedef struct TfLiteOpaqueNode TfLiteOpaqueNode;
typedef struct TfLiteOpaqueTensor TfLiteOpaqueTensor;
typedef struct TfLiteOperator TfLiteOperator;

typedef struct {
  int size;
  int data[];
} TfLiteIntArray;

typedef struct {
  void* data;
  int (*Prepare)(TfLiteOpaqueContext*, TfLiteOpaqueDelegate*, void*);
  int (*CopyFromBufferHandle)(TfLiteOpaqueContext*, TfLiteOpaqueDelegate*, void*, int, TfLiteOpaqueTensor*);
  int (*CopyToBufferHandle)(TfLiteOpaqueContext*, TfLiteOpaqueDelegate*, void*, int, TfLiteOpaqueTensor*);
  void (*FreeBufferHandle)(TfLiteOpaqueContext*, TfLiteOpaqueDelegate*, void*, int*);
  int64_t flags;
} TfLiteOpaqueDelegateBuilder;

enum { kOk = 0, kBuiltinDelegate = 51 };

static struct {
  TfLiteModel* (*model_create)(const void*, size_t);
  void (*model_delete)(TfLiteModel*);
  TfLiteInterpreterOptions* (*options_create)(void);
  void (*options_delete)(TfLiteInterpreterOptions*);
  void (*options_set_threads)(TfLiteInterpreterOptions*, int32_t);
  void (*options_add_delegate)(TfLiteInterpreterOptions*, TfLiteOpaqueDelegate*);
  TfLiteInterpreter* (*interpreter_create)(const TfLiteModel*, const TfLiteInterpreterOptions*);
  void (*interpreter_delete)(TfLiteInterpreter*);
  int (*allocate)(TfLiteInterpreter*);
  int (*invoke)(TfLiteInterpreter*);
  int32_t (*input_count)(const TfLiteInterpreter*);
  TfLiteTensor* (*input)(const TfLiteInterpreter*, int32_t);
  int32_t (*output_count)(const TfLiteInterpreter*);
  const TfLiteTensor* (*output)(const TfLiteInterpreter*, int32_t);
  const char* (*tensor_name)(const TfLiteTensor*);
  int (*tensor_type)(const TfLiteTensor*);
  int32_t (*tensor_dims)(const TfLiteTensor*);
  int32_t (*tensor_dim)(const TfLiteTensor*, int32_t);
  size_t (*tensor_bytes)(const TfLiteTensor*);
  int (*copy_from)(TfLiteTensor*, const void*, size_t);
  int (*copy_to)(const TfLiteTensor*, void*, size_t);
  TfLiteOpaqueDelegate* (*delegate_create)(const TfLiteOpaqueDelegateBuilder*);
  void (*delegate_delete)(TfLiteOpaqueDelegate*);
  int (*plan)(TfLiteOpaqueContext*, TfLiteIntArray**);
  int (*node)(TfLiteOpaqueContext*, int, TfLiteOpaqueNode**, TfLiteOperator**);
  int (*builtin_code)(const TfLiteOperator*);
} rt;

static pthread_once_t rt_once = PTHREAD_ONCE_INIT;
static const char* rt_missing = "libLiteRt.so";

static void bind_runtime(void) {
  void* lib = dlopen("libLiteRt.so", RTLD_NOW);
  if (lib == NULL) return;
#define BIND(field, symbol)                  \
  *(void**)&rt.field = dlsym(lib, symbol);   \
  if (rt.field == NULL) {                    \
    rt_missing = symbol;                     \
    return;                                  \
  }
  BIND(model_create, "TfLiteModelCreate")
  BIND(model_delete, "TfLiteModelDelete")
  BIND(options_create, "TfLiteInterpreterOptionsCreate")
  BIND(options_delete, "TfLiteInterpreterOptionsDelete")
  BIND(options_set_threads, "TfLiteInterpreterOptionsSetNumThreads")
  BIND(options_add_delegate, "TfLiteInterpreterOptionsAddDelegate")
  BIND(interpreter_create, "TfLiteInterpreterCreate")
  BIND(interpreter_delete, "TfLiteInterpreterDelete")
  BIND(allocate, "TfLiteInterpreterAllocateTensors")
  BIND(invoke, "TfLiteInterpreterInvoke")
  BIND(input_count, "TfLiteInterpreterGetInputTensorCount")
  BIND(input, "TfLiteInterpreterGetInputTensor")
  BIND(output_count, "TfLiteInterpreterGetOutputTensorCount")
  BIND(output, "TfLiteInterpreterGetOutputTensor")
  BIND(tensor_name, "TfLiteTensorName")
  BIND(tensor_type, "TfLiteTensorType")
  BIND(tensor_dims, "TfLiteTensorNumDims")
  BIND(tensor_dim, "TfLiteTensorDim")
  BIND(tensor_bytes, "TfLiteTensorByteSize")
  BIND(copy_from, "TfLiteTensorCopyFromBuffer")
  BIND(copy_to, "TfLiteTensorCopyToBuffer")
  BIND(delegate_create, "TfLiteOpaqueDelegateCreate")
  BIND(delegate_delete, "TfLiteOpaqueDelegateDelete")
  BIND(plan, "TfLiteOpaqueContextGetExecutionPlan")
  BIND(node, "TfLiteOpaqueContextGetNodeAndRegistration")
  BIND(builtin_code, "TfLiteOperatorGetBuiltInCode")
#undef BIND
  rt_missing = NULL;
}

typedef struct {
  bool seen;
  int nodes;
  int kernels;
} PlanCount;

static int count_plan(TfLiteOpaqueContext* context, TfLiteOpaqueDelegate* delegate, void* data) {
  (void)delegate;
  PlanCount* count = data;
  TfLiteIntArray* plan = NULL;
  if (rt.plan(context, &plan) != kOk || plan == NULL) return 1;
  int kernels = 0;
  for (int i = 0; i < plan->size; i++) {
    TfLiteOpaqueNode* node = NULL;
    TfLiteOperator* operator = NULL;
    if (rt.node(context, plan->data[i], &node, &operator) != kOk || operator == NULL) return 1;
    if (rt.builtin_code(operator) == kBuiltinDelegate) kernels++;
  }
  count->seen = true;
  count->nodes = plan->size;
  count->kernels = kernels;
  return kOk;
}

typedef struct {
  jobject model_bytes;
  TfLiteModel* model;
  TfLiteInterpreter* interpreter;
  void* plugin;
  void (*plugin_destroy)(void*);
  void* accelerator;
  TfLiteOpaqueDelegate* counters[2];
  PlanCount before;
  PlanCount after;
} Session;

static _Thread_local char plugin_error[256];

static void keep_plugin_error(const char* message) {
  snprintf(plugin_error, sizeof plugin_error, "%s", message == NULL ? "" : message);
}

static void fail(JNIEnv* env, const char* what, const char* detail) {
  char message[384];
  snprintf(message, sizeof message, "%s%s%s", what, detail == NULL || *detail == 0 ? "" : ": ", detail == NULL ? "" : detail);
  jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
  if (type != NULL) (*env)->ThrowNew(env, type, message);
}

static void release(JNIEnv* env, Session* session) {
  // The interpreter points at its delegates, and the model at the Java buffer, until each is deleted.
  if (session->interpreter != NULL) rt.interpreter_delete(session->interpreter);
  if (session->accelerator != NULL) session->plugin_destroy(session->accelerator);
  for (int i = 0; i < 2; i++) {
    if (session->counters[i] != NULL) rt.delegate_delete(session->counters[i]);
  }
  if (session->model != NULL) rt.model_delete(session->model);
  if (session->plugin != NULL) dlclose(session->plugin);
  if (session->model_bytes != NULL) (*env)->DeleteGlobalRef(env, session->model_bytes);
  free(session);
}

static TfLiteOpaqueDelegate* counter(PlanCount* count) {
  TfLiteOpaqueDelegateBuilder builder = {.data = count, .Prepare = count_plan};
  return rt.delegate_create(&builder);
}

static void* make_accelerator(JNIEnv* env, Session* session, jstring library, jobjectArray keys, jobjectArray values) {
  const char* name = (*env)->GetStringUTFChars(env, library, NULL);
  if (name == NULL) return NULL;
  session->plugin = dlopen(name, RTLD_NOW);
  (*env)->ReleaseStringUTFChars(env, library, name);
  if (session->plugin == NULL) {
    fail(env, "delegate library did not load", dlerror());
    return NULL;
  }
  void* (*create)(const char* const*, const char* const*, size_t, void (*)(const char*));
  *(void**)&create = dlsym(session->plugin, "tflite_plugin_create_delegate");
  *(void**)&session->plugin_destroy = dlsym(session->plugin, "tflite_plugin_destroy_delegate");
  if (create == NULL || session->plugin_destroy == NULL) {
    fail(env, "delegate library has no plugin entry points", NULL);
    return NULL;
  }
  jsize n = (*env)->GetArrayLength(env, keys);
  if ((*env)->GetArrayLength(env, values) != n) {
    fail(env, "delegate option keys and values differ in length", NULL);
    return NULL;
  }
  const char** k = calloc((size_t)n + 1, sizeof *k);
  const char** v = calloc((size_t)n + 1, sizeof *v);
  jsize held = 0;
  bool ok = k != NULL && v != NULL;
  for (; ok && held < n; held++) {
    jstring key = (*env)->GetObjectArrayElement(env, keys, held);
    jstring value = (*env)->GetObjectArrayElement(env, values, held);
    k[held] = (*env)->GetStringUTFChars(env, key, NULL);
    v[held] = (*env)->GetStringUTFChars(env, value, NULL);
    ok = k[held] != NULL && v[held] != NULL;
    (*env)->DeleteLocalRef(env, key);
    (*env)->DeleteLocalRef(env, value);
  }
  void* accelerator = NULL;
  if (ok) {
    plugin_error[0] = 0;
    accelerator = create(k, v, (size_t)n, keep_plugin_error);
  }
  for (jsize i = 0; i < n && k != NULL && v != NULL; i++) {
    jstring key = (*env)->GetObjectArrayElement(env, keys, i);
    jstring value = (*env)->GetObjectArrayElement(env, values, i);
    if (k[i] != NULL) (*env)->ReleaseStringUTFChars(env, key, k[i]);
    if (v[i] != NULL) (*env)->ReleaseStringUTFChars(env, value, v[i]);
    (*env)->DeleteLocalRef(env, key);
    (*env)->DeleteLocalRef(env, value);
  }
  free(k);
  free(v);
  if (accelerator == NULL && !(*env)->ExceptionCheck(env)) fail(env, "delegate was not created", plugin_error);
  return accelerator;
}

#define SHIM(type, name) JNIEXPORT type JNICALL Java_com_onelastcut_ml_QnnShim_##name

// A null library opens the model with no accelerator, which is how the counting is checked off a Snapdragon.
SHIM(jlong, open)(JNIEnv* env, jobject self, jobject model, jstring library, jobjectArray keys, jobjectArray values) {
  (void)self;
  pthread_once(&rt_once, bind_runtime);
  if (rt_missing != NULL) {
    fail(env, "LiteRT C API is missing", rt_missing);
    return 0;
  }
  void* bytes = (*env)->GetDirectBufferAddress(env, model);
  jlong size = (*env)->GetDirectBufferCapacity(env, model);
  if (bytes == NULL || size <= 0) {
    fail(env, "model is not a direct buffer", NULL);
    return 0;
  }
  Session* session = calloc(1, sizeof *session);
  if (session == NULL) {
    fail(env, "out of memory", NULL);
    return 0;
  }
  session->model_bytes = (*env)->NewGlobalRef(env, model);
  session->model = rt.model_create(bytes, (size_t)size);
  session->counters[0] = counter(&session->before);
  session->counters[1] = counter(&session->after);
  TfLiteInterpreterOptions* options = rt.options_create();
  const char* problem = NULL;
  if (session->model_bytes == NULL || session->model == NULL || session->counters[0] == NULL ||
      session->counters[1] == NULL || options == NULL) {
    problem = "model or options were not created";
  } else if (library != NULL &&
             (session->accelerator = make_accelerator(env, session, library, keys, values)) == NULL) {
    problem = "";
  } else {
    // Delegates are applied in the order they are added.
    rt.options_set_threads(options, 1);
    rt.options_add_delegate(options, session->counters[0]);
    if (session->accelerator != NULL) rt.options_add_delegate(options, session->accelerator);
    rt.options_add_delegate(options, session->counters[1]);
    session->interpreter = rt.interpreter_create(session->model, options);
    if (session->interpreter == NULL) {
      problem = "interpreter was not created";
    } else if (rt.allocate(session->interpreter) != kOk) {
      problem = "tensors were not allocated";
    } else if (!session->before.seen || !session->after.seen || session->before.kernels != 0) {
      problem = "plan was not counted";
    }
  }
  if (options != NULL) rt.options_delete(options);
  if (problem != NULL) {
    release(env, session);
    if (!(*env)->ExceptionCheck(env)) fail(env, problem, NULL);
    return 0;
  }
  return (jlong)(intptr_t)session;
}

// Total nodes, then how many of them the accelerator took: every node it left is still in the plan as itself.
SHIM(jintArray, nodes)(JNIEnv* env, jobject self, jlong handle) {
  (void)self;
  Session* session = (Session*)(intptr_t)handle;
  jint counts[2] = {session->before.nodes, session->before.nodes - (session->after.nodes - session->after.kernels)};
  jintArray result = (*env)->NewIntArray(env, 2);
  if (result != NULL) (*env)->SetIntArrayRegion(env, result, 0, 2, counts);
  return result;
}

static const TfLiteTensor* tensor(jlong handle, jboolean input, jint index) {
  Session* session = (Session*)(intptr_t)handle;
  return input ? rt.input(session->interpreter, index) : rt.output(session->interpreter, index);
}

SHIM(jint, tensorCount)(JNIEnv* env, jobject self, jlong handle, jboolean input) {
  (void)env;
  (void)self;
  Session* session = (Session*)(intptr_t)handle;
  return input ? rt.input_count(session->interpreter) : rt.output_count(session->interpreter);
}

SHIM(jstring, tensorName)(JNIEnv* env, jobject self, jlong handle, jboolean input, jint index) {
  (void)self;
  const char* name = rt.tensor_name(tensor(handle, input, index));
  return (*env)->NewStringUTF(env, name == NULL ? "" : name);
}

SHIM(jint, tensorType)(JNIEnv* env, jobject self, jlong handle, jboolean input, jint index) {
  (void)env;
  (void)self;
  return rt.tensor_type(tensor(handle, input, index));
}

SHIM(jintArray, tensorShape)(JNIEnv* env, jobject self, jlong handle, jboolean input, jint index) {
  (void)self;
  const TfLiteTensor* t = tensor(handle, input, index);
  jint rank = rt.tensor_dims(t);
  if (rank < 0) rank = 0;
  jintArray shape = (*env)->NewIntArray(env, rank);
  for (jint i = 0; shape != NULL && i < rank; i++) {
    jint dim = rt.tensor_dim(t, i);
    (*env)->SetIntArrayRegion(env, shape, i, 1, &dim);
  }
  return shape;
}

SHIM(jint, tensorBytes)(JNIEnv* env, jobject self, jlong handle, jboolean input, jint index) {
  (void)env;
  (void)self;
  return (jint)rt.tensor_bytes(tensor(handle, input, index));
}

static bool copy(JNIEnv* env, Session* session, jobjectArray buffers, bool input) {
  jint count = input ? rt.input_count(session->interpreter) : rt.output_count(session->interpreter);
  if ((*env)->GetArrayLength(env, buffers) != count) return false;
  for (jint i = 0; i < count; i++) {
    jobject buffer = (*env)->GetObjectArrayElement(env, buffers, i);
    void* address = (*env)->GetDirectBufferAddress(env, buffer);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, buffer);
    (*env)->DeleteLocalRef(env, buffer);
    if (address == NULL) return false;
    if (input) {
      TfLiteTensor* t = rt.input(session->interpreter, i);
      if ((jlong)rt.tensor_bytes(t) != capacity || rt.copy_from(t, address, (size_t)capacity) != kOk) return false;
    } else {
      const TfLiteTensor* t = rt.output(session->interpreter, i);
      if ((jlong)rt.tensor_bytes(t) != capacity || rt.copy_to(t, address, (size_t)capacity) != kOk) return false;
    }
  }
  return true;
}

SHIM(void, run)(JNIEnv* env, jobject self, jlong handle, jobjectArray inputs, jobjectArray outputs) {
  (void)self;
  Session* session = (Session*)(intptr_t)handle;
  if (!copy(env, session, inputs, true)) {
    fail(env, "inputs do not match the model", NULL);
  } else if (rt.invoke(session->interpreter) != kOk) {
    fail(env, "invoke failed", NULL);
  } else if (!copy(env, session, outputs, false)) {
    fail(env, "outputs do not match the model", NULL);
  }
}

SHIM(void, close)(JNIEnv* env, jobject self, jlong handle) {
  (void)self;
  release(env, (Session*)(intptr_t)handle);
}

// Qualcomm's delegate answers these two outside the plugin entry points; a library without them answers -1.
SHIM(jint, capability)(JNIEnv* env, jobject self, jstring library, jint capability) {
  (void)self;
  const char* name = (*env)->GetStringUTFChars(env, library, NULL);
  if (name == NULL) return -1;
  void* lib = dlopen(name, RTLD_NOW);
  (*env)->ReleaseStringUTFChars(env, library, name);
  if (lib == NULL) return -1;
  int32_t (*has)(int);
  *(void**)&has = dlsym(lib, "TfLiteQnnDelegateHasCapability");
  jint answer = has == NULL ? -1 : has(capability);
  dlclose(lib);
  return answer;
}

SHIM(jintArray, apiVersion)(JNIEnv* env, jobject self, jstring library) {
  (void)self;
  const char* name = (*env)->GetStringUTFChars(env, library, NULL);
  if (name == NULL) return NULL;
  void* lib = dlopen(name, RTLD_NOW);
  (*env)->ReleaseStringUTFChars(env, library, name);
  if (lib == NULL) return NULL;
  struct Version {
    int major, minor, patch;
  } (*version)(void);
  *(void**)&version = dlsym(lib, "TfLiteQnnDelegateGetApiVersion");
  jintArray result = NULL;
  if (version != NULL) {
    struct Version v = version();
    jint parts[3] = {v.major, v.minor, v.patch};
    result = (*env)->NewIntArray(env, 3);
    if (result != NULL) (*env)->SetIntArrayRegion(env, result, 0, 3, parts);
  }
  dlclose(lib);
  return result;
}
