'use strict';
// Pure-JS stub used when ref-napi/ffi-napi native bindings are unavailable.
// The launcher's Windows API calls are handled by windows-api.js instead.
function FFIFunction(returnType, argTypes) {
    return { ffi_type: {}, size: 4, indirection: 1, _ffiFunction: true, returnType, argTypes };
}
function Callback(returnType, argTypes, ...rest) {
    return rest.length ? rest[rest.length - 1] : function () {};
}
function Library() {
    return new Proxy({}, { get: () => function () { return 0; } });
}
module.exports = {
    Function: FFIFunction,
    Callback,
    Library,
    FFI_OK: 0,
    FFI_BAD_TYPEDEF: 1,
    FFI_BAD_ABI: 2,
    FFI_DEFAULT_ABI: 0,
    FFI_SYSV: 0,
    FFI_WIN64: 0,
    FFI_STDCALL: 0,
    types: { CString: { ffi_type: {}, size: 4, indirection: 1 } },
};
