package org.afferfree;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import org.afferfree.protocol.Titan;
import org.afferfree.protocol.Transport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class UsbPort implements Transport {
    private final UsbDeviceConnection connection;
    private final UsbInterface control, data;
    private final UsbEndpoint in, out;

    static UsbDevice find(UsbManager manager) throws IOException {
        UsbDevice result = null;
        for (UsbDevice d : manager.getDeviceList().values()) {
            if (d.getVendorId() != Titan.VENDOR || d.getProductId() != Titan.PRODUCT) continue;
            if (result != null) throw new IOException("Connect only one Bike+");
            result = d;
        }
        return result;
    }

    UsbPort(UsbManager manager, UsbDevice bike) throws IOException {
        control = usbInterface(bike, UsbConstants.USB_CLASS_COMM);
        data = usbInterface(bike, UsbConstants.USB_CLASS_CDC_DATA);
        in = endpoint(data, UsbConstants.USB_DIR_IN);
        out = endpoint(data, UsbConstants.USB_DIR_OUT);
        connection = manager.openDevice(bike);
        if (connection == null) throw new IOException("Could not open Bike+");
        try {
            // The ACM kernel driver may already own the interfaces.
            if (!connection.claimInterface(control, true) || !connection.claimInterface(data, true)) {
                throw new IOException("USB interface busy");
            }
            byte[] coding = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(Titan.BAUD).put((byte) 0).put((byte) 0).put((byte) 8).array();
            configure(0x20, 0, coding); // CDC SET_LINE_CODING
            configure(0x22, 3, new byte[0]); // DTR + RTS
        } catch (IOException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private static UsbInterface usbInterface(UsbDevice d, int kind) throws IOException {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface port = d.getInterface(i);
            if (port.getInterfaceClass() == kind) return port;
        }
        throw new IOException("Missing CDC interface " + kind);
    }

    private static UsbEndpoint endpoint(UsbInterface port, int direction) throws IOException {
        for (int i = 0; i < port.getEndpointCount(); i++) {
            UsbEndpoint endpoint = port.getEndpoint(i);
            if (endpoint.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                    && endpoint.getDirection() == direction) return endpoint;
        }
        throw new IOException("Missing CDC bulk endpoint");
    }

    private void configure(int request, int value, byte[] params) throws IOException {
        if (connection.controlTransfer(0x21, request, value, control.getId(), params,
                params.length, Titan.TIMEOUT_MS) != params.length) {
            throw new IOException("CDC configuration failed at request " + request);
        }
    }

    @Override public void write(byte[] request) throws IOException {
        if (connection.bulkTransfer(out, request, request.length, Titan.TIMEOUT_MS) != request.length) {
            throw new IOException("Incomplete USB write");
        }
    }

    @Override public int read(byte[] buffer, int timeoutMs) throws IOException {
        int count = connection.bulkTransfer(in, buffer, buffer.length, timeoutMs);
        if (count < 0) throw new IOException("USB timeout or disconnect");
        return count;
    }

    @Override public void close() {
        connection.releaseInterface(data);
        connection.releaseInterface(control);
        connection.close();
    }
}
