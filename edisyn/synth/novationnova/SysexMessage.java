package edisyn.synth.novationnova;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nova Midi Sysex message.
 * This class intends to centralize all specific (to Novation Nova) Midi Sysex Message construction and parsing.
 * <p>
 * No official Nova sysex specification was found; the layout below is derived from a captured
 * current program dump (296 bytes) of a Nova:
 * <pre>
 *   index  0..4  : F0 00 20 29 01   sysex start, Novation ID (3 bytes), device type (synth)
 *   index  5     : 21               Nova
 *   index  6     : device id        (captured: 0F)
 *   index  7     : message type     (captured: 00 = current program dump)
 *   index  8     : unknown          (captured: 09) - not part of the name, meaning not yet known
 *   index  9..   : payload          (current program dump: 286 bytes = 16 bytes program name + 270 bytes data)
 *                  program name: index 9..24, 0x19 is a blank (shown as '_' on the Nova display)
 *   last         : F7               sysex end
 * </pre>
 * TODO - verify the parts marked 'unverified' with more captures (program dump, dump requests, ...)
 */
class SysexMessage {
    enum Type {
        // verified: captured from the Nova
        CURRENT_PROGRAM_DUMP((byte) 0x00, 286),
        // unverified: type values carried over from the A Station, payload size assumed equal to the current dump
        PROGRAM_DUMP((byte) 0x01, 286),
        CURRENT_PROGRAM_DUMP_REQUEST((byte) 0x40),
        PROGRAM_DUMP_REQUEST((byte) 0x41),
        ;

        private static final Map<Byte, Type> typemap = Arrays.stream(values())
        .collect(Collectors.toMap(e -> e.typeValue, Function.identity()));

        private final byte typeValue;
        private final int payloadSize;

        Type(byte typeValue) {
            this(typeValue, 0);
            }

        Type(byte typeValue, int payloadSize) {
            this.typeValue = typeValue;
            this.payloadSize = payloadSize;
            }

        int getPayloadSize() {
            return payloadSize;
            }
        }

    static class Builder {
        private final Type type;
        private final byte[] payload;

        // unverified: 7F used as 'all devices', as on other Novation synths
        private byte deviceId = DEVICE_ID_ALL;
        // unverified: meaning unknown, captured current program dump has 0x09
        private byte headerByte8;

        Builder(Type type) {
            this.type = type;
            payload = new byte[type.payloadSize];
            }

        Builder withDeviceId(byte value) {
            deviceId = value;
            return this;
            }

        Builder withHeaderByte8(byte value) {
            headerByte8 = value;
            return this;
            }

//        Builder withPayload(int index, byte value) {
//            if (index >= payload.length) {
//                throw new IllegalStateException("payload out of boundary ! Type = " + type + ", index = " + index);
//                }
//            payload[index] = value;
//            return this;
//            }

        SysexMessage build() {
            return new SysexMessage(this);
            }
        }

    private static final byte DEVICE_ID_ALL = (byte) 0x7F;

    private static final byte[] START_SEQUENCE = new byte[]{
        (byte) 0xF0,    // Sysex start
        (byte) 0x00,    // Novation ID1
        (byte) 0x20,    // Novation ID2
        (byte) 0x29,    // Novation ID3
        (byte) 0x01,    // DeviceType (synth)
        (byte) 0x21,    // Nova
        (byte) 0x00,    // device id
        (byte) 0x00,    // message type
        (byte) 0x00     // unknown (header byte 8)
        };

    // number of leading bytes identifying a Nova message (sysex start up to and including the Nova byte)
    private static final int ID_LENGTH = 6;
    private static final int INDEX_DEVICE_ID = 6;
    private static final int INDEX_TYPE = 7;
    private static final int INDEX_HEADER_BYTE_8 = 8;

    // program name: first bytes of a program dump payload
    private static final int NAME_LENGTH = 16;
    // character used by the Nova for a blank in the program name (shown as '_' on the display)
    private static final byte NAME_BLANK = (byte) 0x19;

    private static final byte[] END_SEQUENCE = new byte[]{
        (byte) 0xF7    // Sysex end
        };

    private final byte[] bytes;
    private final Type type;

    SysexMessage(Builder builder) {
        this.type = builder.type;
        bytes = new byte[START_SEQUENCE.length + builder.payload.length + END_SEQUENCE.length];
        int index = 0;
        for (byte b : START_SEQUENCE) {
            bytes[index++] = b;
            }
        for (byte b : builder.payload) {
            bytes[index++] = b;
            }
        for (byte b : END_SEQUENCE) {
            bytes[index++] = b;
            }
        bytes[INDEX_DEVICE_ID] = builder.deviceId;
        bytes[INDEX_TYPE] = builder.type.typeValue;
        bytes[INDEX_HEADER_BYTE_8] = builder.headerByte8;
        validate(bytes);
        }

    SysexMessage(byte[] bytes) {
        this.bytes = validate(bytes);
        this.type = Type.typemap.get(bytes[INDEX_TYPE]);
        }

    static SysexMessage parse(byte[] bytes) {
        return new SysexMessage(bytes);
        }

    // get type
    Type getType() {
        return type;
        }

    // get FULL Sysex message as byte array
    byte[] getBytes() {
        return bytes;
        }

    // get the message payload
    byte[] getPayload() {
        return Arrays.copyOfRange(bytes, START_SEQUENCE.length, bytes.length - END_SEQUENCE.length);
        }

    byte getDeviceId() {
        return bytes[INDEX_DEVICE_ID];
        }

    byte getHeaderByte8() {
        return bytes[INDEX_HEADER_BYTE_8];
        }

    // get the program name (program dumps only), trailing blanks removed
    String getName() {
        if (type != Type.CURRENT_PROGRAM_DUMP && type != Type.PROGRAM_DUMP) {
            throw new IllegalStateException("no program name in message type " + type);
            }
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < NAME_LENGTH; i++) {
            byte b = bytes[START_SEQUENCE.length + i];
            name.append(b == NAME_BLANK ? ' ' : (b >= 0x20 && b < 0x7F) ? (char) b : '?');
            }
        return name.toString().replaceAll("\\s+$", "");
        }

    private byte[] validate(byte[] bytes) {
        if (bytes.length < START_SEQUENCE.length + END_SEQUENCE.length) {
            throw new IllegalStateException("Message too short: " + bytes.length + " bytes");
            }
        if (!arrayEquals(bytes, 0, ID_LENGTH, START_SEQUENCE, 0, ID_LENGTH)) {
            throw new IllegalStateException("Invalid start sequence");
            }
        SysexMessage.Type type = Type.typemap.get(bytes[INDEX_TYPE]);
        if (type == null) {
            throw new IllegalStateException("Unknown message type " + bytes[INDEX_TYPE]);
            }
        // validate length
        int expectedLength = START_SEQUENCE.length + type.payloadSize + END_SEQUENCE.length;
        int actualLength = bytes.length;
        if (actualLength != expectedLength) {
            throw new IllegalStateException("Invalid message length for type " + type + ", expected " + expectedLength + ", but was " + actualLength);
            }
        if (!arrayEquals(bytes, actualLength - END_SEQUENCE.length, actualLength, END_SEQUENCE, 0, END_SEQUENCE.length)) {
            throw new IllegalStateException("Invalid end sequence");
            }
        return bytes;
        }

    private boolean arrayEquals(byte[] bytes1, int from1, int to1, byte[] bytes2, int from2, int to2)
        {
        if (to1 >= from1 &&
            to2 >= from2 &&
            to1 - from1 == to2 - from2)
            {
            for(int i = 0; i < (to1 - from1); i++)
                {
                if (bytes1[i + from1] != bytes2[i + from2]) return false;
                }
            return true;
            }
        else return false;

        //return Arrays.equals(bytes1, from1, to1, bytes2, from2, to2);
        }
    }
