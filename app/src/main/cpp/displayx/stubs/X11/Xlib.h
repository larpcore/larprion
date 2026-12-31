#pragma once
// The slice of Xlib the DisplayX layer is compiled against; the real types come from the guest's libX11.
typedef struct _XDisplay Display;
typedef unsigned long Window;
typedef unsigned long VisualID;
typedef unsigned long Drawable;
