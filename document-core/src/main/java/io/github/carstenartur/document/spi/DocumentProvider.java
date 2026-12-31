// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

/** An installed factory. Keep mutable job state in the source or target it creates. */
public interface DocumentProvider {
    String format();

    default Descriptor descriptor() { return Descriptor.of(format()); }
}
