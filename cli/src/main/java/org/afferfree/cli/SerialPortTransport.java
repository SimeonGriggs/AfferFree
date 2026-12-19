package org.afferfree.cli;

import com.fazecast.jSerialComm.SerialPort;
import org.afferfree.protocol.Titan;
import org.afferfree.protocol.Transport;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

final class SerialPortTransport implements Transport {
    private final SerialPort port;

    static List<SerialPort> detected() {
        return Arrays.stream(SerialPort.getCommPorts())
                .filter(p -> p.getVendorID() == Titan.VENDOR && p.getProductID() == Titan.PRODUCT)
                .toList();
    }

    SerialPortTransport(String name) throws IOException {
        if ("auto".equals(name)) {
            List<SerialPort> bikes = detected();
            if (bikes.size() != 1) throw new IOException("Expected one Titan, found " + bikes.size());
            port = bikes.get(0);
        } else {
            port = Arrays.stream(SerialPort.getCommPorts())
                    .filter(p -> name.equals(p.getSystemPortName()) || name.equals(p.getSystemPortPath()))
                    .findFirst().orElseThrow(() -> new IOException("Port not found: " + name));
        }
        port.setComPortParameters(Titan.BAUD, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
        if (!port.openPort()) throw new IOException("Cannot open " + port.getSystemPortPath());
        port.flushIOBuffers();
    }

    @Override public void write(byte[] request) throws IOException {
        if (port.writeBytes(request, request.length) != request.length) {
            throw new IOException("Incomplete serial write");
        }
    }

    @Override public int read(byte[] buffer, int timeoutMs) throws IOException {
        if (!port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, timeoutMs, 0)) {
            throw new IOException("Cannot set serial timeout");
        }
        int count = port.readBytes(buffer, buffer.length);
        if (count < 0) throw new IOException("Serial read failed");
        return count;
    }

    @Override public void close() { port.closePort(); }
}
