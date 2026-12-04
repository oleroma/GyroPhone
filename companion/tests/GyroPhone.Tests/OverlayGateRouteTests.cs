using GyroPhone.Host;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;

namespace GyroPhone.Tests;

/// <summary>While the controller drives the gyro, only the overlay packet goes through the gyro gate; the other overlay data goes as it came.</summary>
public class OverlayGateRouteTests
{
    [Fact]
    public void OnlyTheOverlayPacketIsGated()
    {
        var h = new Harness();
        h.Settings.Overlays.Add(new OverlaySettings { Kind = OverlayKind.Shape, Shown = true });
        h.Engine.OverlayWake = null; // the inbox is read here, not by the overlay side
        var phone = h.NewPhone();
        h.Connect(phone);
        h.Overlays.SetOverlay(true);
        var pad = new byte[Wire.PadGyroPlain];
        new PadGyroConfig { Enabled = true }.Encode(pad);
        h.Send(phone, phone.Sealed(PacketType.PadGyro, pad));
        var inbox = h.Engine.Shared.Overlays;
        inbox.SkipAll();

        h.Send(phone, phone.Sealed(PacketType.OverlaySamples, new byte[Wire.OverlaySamplesPlain]));
        h.Send(phone, phone.Sealed(PacketType.Overlay, new byte[Wire.OverlayPlain]));

        var seen = new List<(OverlayInbox.Kind Kind, bool Gated)>();
        while (inbox.TryPeek(out var slot))
        {
            seen.Add((slot.Kind, slot.Gated));
            inbox.Release();
        }
        Assert.Equal([(OverlayInbox.Kind.Samples, false), (OverlayInbox.Kind.Overlay, true)], seen);
    }
}
