#import <Foundation/Foundation.h>
#include "NSError+SimpleConstructor.h"


/** Optional behavior when encoding JSON data */
typedef enum {
    KSJSONEncodeOptionNone = 0,

    /** Indent 4 spaces per object/array level */
            KSJSONEncodeOptionPretty = 1,

    /** Sort object contents by key name */
            KSJSONEncodeOptionSorted = 2,
} KSJSONEncodeOption;


/** Optional behavior when decoding JSON data */
typedef enum {
    KSJSONDecodeOptionNone = 0,

    /** Normally, null elements get stored as [NSNull null].
     * If this option is set, do not store anything when a null element is
     * encountered inside an array.
     */
            KSJSONDecodeOptionIgnoreNullInArray = 1,

    /** Normally, null elements get stored as [NSNull null].
     * If this option is set, do not store anything when a null element is
     * encountered inside an object.
     */
            KSJSONDecodeOptionIgnoreNullInObject = 2,

    /** Convenience enum to ignore nulls in arrays and objects. */
            KSJSONDecodeOptionIgnoreAllNulls = 3,

    /** If an error is encountered, return the partially decoded object. */
            KSJSONDecodeOptionKeepPartialObject = 4,
} KSJSONDecodeOption;


/**
 * Encodes and decodes UTF-8 JSON data.
 */
@
interface KSJSONCodec :
NSObject

/** Encode an object to JSON data.
 *
 * @param object The array or dictionary to encode.
 *
 * @param options Options for how to encode the data.
 *
 * @param error Place to store any error that occurs (nil = ignore). Will be
 *              set to nil on success.
 *
 * @return The encoded UTF-8 JSON data or nil if an error occurred.
 */
+ (NSData*)
encode: (id)
object
        options:
(KSJSONEncodeOption)
options
        error:
(NSError**)
error;

/** Decode JSON data to an object.
 *
 * @param JSONData The UTF-8 data to decode.
 *
 * @param options Options for how to decode the data.
 *
 * @param error Place to store any error that occurs (nil = ignore). Will be
 *              set to nil on success.
 *
 * @return The decoded object or, if the KSJSONDecodeOptionKeepPartialFile
 *         option is not set, nil when an error occurs.
 */
+ (id)
decode: (NSData * )
JSONData
        options:
(KSJSONDecodeOption)
options
        error:
(NSError**)
error;

@end
