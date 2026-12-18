using Android.Content;
using Android.Views;
using Microsoft.Maui.Handlers;
using Microsoft.Maui.Platform;

namespace SolarBmsMonitor.App.Platforms.Android;

// A page must fit its Android fragment. An unbounded MAUI measurement can
// otherwise place the entire scanner off-screen or allocate a huge bitmap.
public sealed class ViewportPageHandler : PageHandler
{
    protected override ContentViewGroup CreatePlatformView()
    {
        var page = new ViewportGroup(Context) { CrossPlatformLayout = VirtualView };
        page.SetClipChildren(false);
        return page;
    }

    private sealed class ViewportGroup(Context context) : ContentViewGroup(context)
    {
        protected override void OnMeasure(int widthMeasureSpec, int heightMeasureSpec)
        {
            base.OnMeasure(widthMeasureSpec, heightMeasureSpec);
            SetMeasuredDimension(
                Constrain(widthMeasureSpec, MeasuredWidth),
                Constrain(heightMeasureSpec, MeasuredHeight)
            );
        }

        private static int Constrain(int spec, int measured) =>
            MeasureSpec.GetMode(spec) switch
            {
                MeasureSpecMode.Exactly => MeasureSpec.GetSize(spec),
                MeasureSpecMode.AtMost => Math.Min(measured, MeasureSpec.GetSize(spec)),
                _ => measured,
            };
    }
}
