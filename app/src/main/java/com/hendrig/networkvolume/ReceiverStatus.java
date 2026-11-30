package com.hendrig.networkvolume;

/** A snapshot of the receiver's main zone as reported by the receiver itself. */
final class ReceiverStatus {
    final int volumeUnits;
    final boolean isMuted;
    final boolean isPoweredOn;

    ReceiverStatus(int volumeUnits, boolean isMuted, boolean isPoweredOn) {
        this.volumeUnits = volumeUnits;
        this.isMuted = isMuted;
        this.isPoweredOn = isPoweredOn;
    }
}
