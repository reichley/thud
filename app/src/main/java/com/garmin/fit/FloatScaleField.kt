package com.garmin.fit

/**
 * `field_description.scale` is uint8 in FIT SDK 21.194, so [FieldDescriptionMesg.setScale]
 * cannot store 1000: the value is range-corrected to the uint8 invalid marker and Garmin
 * Connect keeps plotting raw millimeters per second.
 *
 * This field is float32, which the definition message carries as scale 1000. Decoders that
 * honor the definition divide m/s×1000 developer fields down to m/s.
 */
internal class FloatScaleField(scale: Float) : Field(
    "scale",
    FieldDescriptionMesg.ScaleFieldNum,
    Fit.BASE_TYPE_FLOAT32,
    1.0,
    0.0,
    "",
    false,
    Profile.Type.FLOAT32
) {
    init {
        setValue(scale)
    }
}
