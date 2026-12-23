namespace GyroPhone.Host.Perf;

/// <summary>One UDP datagram as Windows received it: when (QPC µs), its size and the sender's port.</summary>
public readonly record struct Arrival(long AtUs, int Bytes, ushort Port);

/// <summary>The newest datagram arrivals, for Diagnostics' network arrival watch. Not thread-safe.</summary>
public sealed class ArrivalRing
{
    private Arrival[] _ring = [];
    private long _head;

    public int Capacity => _ring.Length;
    public int Count => (int)Math.Min(_head, _ring.Length);

    /// <summary>Adds one, over the oldest when full; dropped while the capacity is 0.</summary>
    public void Add(Arrival a)
    {
        if (_ring.Length == 0) return;
        _ring[_head++ % _ring.Length] = a;
    }

    /// <summary>Another capacity: the newest arrivals that fit stay.</summary>
    public void Resize(int capacity)
    {
        if (capacity == _ring.Length) return;
        var kept = Newest(Math.Min(Count, capacity));
        _ring = new Arrival[capacity];
        kept.CopyTo(_ring, 0);
        _head = kept.Length;
    }

    /// <summary>The newest <paramref name="n"/> (at most <see cref="Count"/>), oldest first.</summary>
    public Arrival[] Newest(int n)
    {
        var list = new Arrival[n];
        for (int k = 0; k < n; k++) list[k] = _ring[(_head - n + k) % _ring.Length];
        return list;
    }
}
